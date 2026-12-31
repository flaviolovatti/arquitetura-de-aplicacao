package aplicacao.ports;

import static aplicacao.common.Console.brl;
import static aplicacao.common.Console.say;
import static aplicacao.common.Console.section;
import static aplicacao.common.Console.title;

import aplicacao.common.Checks;

import aplicacao.ports.after.Wiring;
import aplicacao.ports.after.adapters.CsvImportAdapter;
import aplicacao.ports.after.adapters.HttpCheckoutAdapter;
import aplicacao.ports.after.adapters.PagaFacilPaymentAdapter;
import aplicacao.ports.after.adapters.PixNowPaymentAdapter;
import aplicacao.ports.after.core.CheckoutUseCase;
import aplicacao.ports.after.core.OrderResult;
import aplicacao.ports.after.core.PaymentGateway;
import aplicacao.ports.after.core.PlaceOrder;
import aplicacao.ports.after.core.PlaceOrderCommand;
import aplicacao.ports.after.testing.Fakes;
import aplicacao.ports.after.testing.PaymentGatewayContract;
import aplicacao.ports.before.B2bImportJob;
import aplicacao.ports.before.CheckoutController;
import aplicacao.ports.before.Config;
import aplicacao.ports.modern.Adapters;
import aplicacao.ports.modern.Checkout;
import aplicacao.ports.modern.Checkout.Command;
import aplicacao.ports.modern.Checkout.Outcome;
import aplicacao.ports.modern.Checkout.Payment;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Demo do Ports & Adapters com o checkout da loja em 4 cenários.
 * Acompanhe a saída junto com docs/nivel-3/07-ports-and-adapters.html.
 */
public class PortsAndAdaptersDemo {

    static final Map<String, Long> PRICES = new LinkedHashMap<>();

    static {
        Catalog.PRODUCTS.forEach((sku, p) -> PRICES.put(sku, p.priceCents()));
    }

    public static void main(String[] args) {
        Locale.setDefault(Locale.forLanguageTag("pt-BR"));
        scenario1_before();
        scenario2_after();
        scenario3_newGateway();
        scenario4_modern();
    }

    static void scenario1_before() {
        title("Cenário 1 — Antes: a regra mora no controller, e o job tem uma cópia velha");
        Config.gateway = "pagafacil";
        Database db = new Database();
        PagaFacilSdk pf = new PagaFacilSdk();
        MailServer mail = new MailServer();
        CheckoutController controller = new CheckoutController(db, pf, new PixNowApi(), mail);
        B2bImportJob job = new B2bImportJob(db, pf, new PixNowApi(), mail);

        String ana = controller.post(Sample.ANA);
        say("site   ana   FONE+CAPA  → %s", ana);
        Checks.equal("201 Created · pedido P-101 · R$ 249,80", ana, "antes: o site cobra R$ 249,80 da ana");
        List<String> report = job.run(Sample.B2B_CSV);
        Checks.equal(List.of("loja-norte · P-102 · R$ 399,70", "loja-sul · recusado", "loja-leste · P-103 · R$ 259,50"),
                report, "antes: o job cobra frete acima de R$ 200 (cópia velha da regra)");
        say("csv    %s  💥 frete cobrado: R$ 379,80 já passa de R$ 200", report.get(0));
        int canecas = db.stock("CANECA");
        Checks.equal(0, canecas, "antes: a recusa da loja-sul deixou as canecas reservadas");
        say("csv    %s  💥 reservou antes de cobrar: CANECA %d → %d e ficou assim",
                report.get(1), 3, canecas);
        say("csv    %s  💥 frete de novo: deveria ser R$ 239,60", report.get(2));
        String bruno = controller.post(Sample.BRUNO);
        Checks.that(bruno.startsWith("409 Conflict"), "antes: o bruno leva 409 com as canecas na prateleira");
        say("site   bruno CANECA×2   → %s  💥 as 3 canecas estão na prateleira", bruno);

        section("Testar a regra do frete");
        String[][] cases = {{"FONE:1", "R$ 209,80"}, {"FONE:1,CAPA:1", "R$ 249,80"}, {"CAPA:3", "R$ 199,60"}};
        say("sandbox do PagaFácil fora do ar (acontece toda semana):");
        int refused = 0;
        for (String[] c : cases) {
            PagaFacilSdk down = new PagaFacilSdk();
            down.setOnline(false);
            CheckoutController ctl = new CheckoutController(new Database(), down, new PixNowApi(), new MailServer());
            try {
                say("  %-14s esperado %-10s → %s", c[0], c[1], ctl.post(Sample.form("teste", c[0], "tok_ok")));
            } catch (IllegalStateException e) {
                refused++;
                say("  %-14s esperado %-10s → 💥 %s", c[0], c[1], e.getMessage());
            }
        }
        Checks.equal(cases.length, refused, "antes: sandbox fora derruba todo teste da regra do frete");
        PagaFacilSdk sandbox = new PagaFacilSdk();
        MailServer smtp = new MailServer();
        int sql = 0;
        say("sandbox no ar:");
        for (String[] c : cases) {
            Database fresh = new Database();
            String r = new CheckoutController(fresh, sandbox, new PixNowApi(), smtp).post(Sample.form("teste", c[0], "tok_ok"));
            sql += fresh.statements();
            say("  %-14s esperado %-10s → %s %s", c[0], c[1], r.substring(r.lastIndexOf("R$")), r.endsWith(c[1]) ? "✓" : "✗");
            Checks.that(r.endsWith(c[1]), "antes: com o sandbox no ar a regra do frete dá " + c[1] + " para " + c[0]);
        }
        Checks.equal(List.of(3, 3, 15), List.of(sandbox.charged().size(), smtp.sent().size(), sql),
                "antes: 3 testes custam 3 cobranças, 3 e-mails e 15 SQL");
        say("passou, mas custou: %d cobranças no sandbox, %d e-mails enviados de verdade, %d comandos SQL.",
                sandbox.charged().size(), smtp.sent().size(), sql);
        say("A regra está certa. O teste é que não consegue chegar nela sem passar pela infraestrutura toda.");
    }

    static void scenario2_after() {
        title("Cenário 2 — Depois: um núcleo, duas portas de entrada, quatro de saída");
        Database db = new Database();
        PagaFacilSdk pf = new PagaFacilSdk();
        MailServer mail = new MailServer();
        CheckoutUseCase checkout = Wiring.production(db, Wiring.gateway("pagafacil", pf, new PixNowApi()), mail);
        HttpCheckoutAdapter http = new HttpCheckoutAdapter(checkout);
        CsvImportAdapter csv = new CsvImportAdapter(checkout);

        String ana = http.post(Sample.ANA);
        say("site   ana   FONE+CAPA  → %s", ana);
        String beforeAna = new CheckoutController(new Database(), new PagaFacilSdk(), new PixNowApi(), new MailServer())
                .post(Sample.ANA);
        Checks.equal(beforeAna, ana, "depois = antes na resposta do site para a ana");
        List<String> lines = csv.run(Sample.B2B_CSV);
        for (String line : lines) {
            say("csv    %s", line);
        }
        Checks.equal(List.of("loja-norte · P-102 · R$ 379,80", "loja-sul · recusado", "loja-leste · P-103 · R$ 239,60"),
                lines, "depois: o CSV usa a mesma regra do frete que o site");
        String bruno = http.post(Sample.BRUNO);
        say("site   bruno CANECA×2   → %s", bruno);
        Checks.equal("201 Created · pedido P-104 · R$ 99,70", bruno, "depois: o bruno compra as canecas que a recusa não prendeu");
        int canecas = db.stock("CANECA");
        Checks.equal(1, canecas, "depois: só a compra do bruno baixou o estoque de CANECA");
        Checks.equal(List.of(24980L, 37980L, 0L, 23960L, 9970L), pf.charged(), "depois: o PagaFácil cobrou os totais certos");
        say("estoque de CANECA: %d · a recusa da loja-sul não reservou nada", canecas);

        section("PagaFácil fora do ar");
        pf.setOnline(false);
        int before = db.stock("FONE");
        String carla = http.post(Sample.form("carla", "FONE:1", "tok_ok"));
        say("site   carla FONE×1     → %s", carla);
        Checks.that(carla.startsWith("503 "), "depois: gateway fora vira 503, sem exceção");
        Checks.equal(before, db.stock("FONE"), "depois: gateway fora não reserva estoque");
        say("estoque de FONE: %d → %d · a exceção do SDK virou UNAVAILABLE no adaptador", before, db.stock("FONE"));
        pf.setOnline(true);

        section("Testar o núcleo com adaptadores de teste");
        record Case(String name, String items, String token, boolean offline, Predicate<Probe> check) {
        }
        List<Case> cases = List.of(
                new Case("frete abaixo de R$ 200", "FONE:1", "tok_ok", false,
                        p -> p.result.status() == OrderResult.Status.PLACED && p.result.totalCents() == 20980),
                new Case("frete grátis a partir de R$ 200", "FONE:1,CAPA:1", "tok_ok", false,
                        p -> p.result.totalCents() == 24980),
                new Case("sem estoque não cobra", "MOCHILA:1", "tok_ok", false,
                        p -> p.result.status() == OrderResult.Status.OUT_OF_STOCK && p.gateway.charged.isEmpty()),
                new Case("recusado não reserva nem avisa", "CANECA:3", "tok_recusado", false,
                        p -> p.result.status() == OrderResult.Status.DECLINED
                                && p.inventory.available("CANECA") == 3 && p.notifier.messages.isEmpty()),
                new Case("gateway fora não reserva", "FONE:1", "tok_ok", true,
                        p -> p.result.status() == OrderResult.Status.PAYMENT_UNAVAILABLE && p.inventory.available("FONE") == 5));
        int passed = 0;
        for (Case c : cases) {
            Probe p = new Probe();
            p.gateway.offline = c.offline;
            Map<String, Integer> items = new LinkedHashMap<>();
            for (String part : c.items.split(",")) {
                items.put(part.split(":")[0], Integer.parseInt(part.split(":")[1]));
            }
            p.result = new PlaceOrder(p.inventory, p.gateway, p.orders, p.notifier)
                    .place(new PlaceOrderCommand("teste", "teste@email.com", items, c.token));
            boolean ok = c.check.test(p);
            passed += ok ? 1 : 0;
            say("%s %-32s → %s", ok ? "✓" : "✗", c.name, p.result.status());
        }
        Checks.equal(cases.size(), passed, "depois: o núcleo passa nos 5 casos só com adaptadores de teste");
        say("%d/%d · banco, SDK e SMTP instanciados: nenhum · e-mails enviados: 0", passed, cases.size());
        Map<String, Long> freight = Map.of("FONE:1", 20980L, "FONE:1,CAPA:1", 24980L, "CAPA:3", 19960L);
        freight.forEach((items, total) -> {
            Probe p = new Probe();
            Map<String, Integer> cart = new LinkedHashMap<>();
            for (String part : items.split(",")) {
                cart.put(part.split(":")[0], Integer.parseInt(part.split(":")[1]));
            }
            long got = new PlaceOrder(p.inventory, p.gateway, p.orders, p.notifier)
                    .place(new PlaceOrderCommand("teste", "teste@email.com", cart, "tok_ok")).totalCents();
            Checks.equal(total, got, "depois = antes na regra do frete para " + items);
        });
    }

    /** As quatro portas de saída de um teste, em memória. */
    static final class Probe {
        final Fakes.InMemoryInventory inventory = new Fakes.InMemoryInventory(Catalog.initialStock(), PRICES);
        final Fakes.FakePaymentGateway gateway = new Fakes.FakePaymentGateway();
        final Fakes.InMemoryOrderStore orders = new Fakes.InMemoryOrderStore();
        final Fakes.RecordingNotifier notifier = new Fakes.RecordingNotifier();
        OrderResult result;
    }

    static void scenario3_newGateway() {
        title("Cenário 3 — Troca de gateway: PagaFácil → PixNow");
        section("Antes: Config.gateway = \"pixnow\", um if em cada classe que cobra");
        Config.gateway = "pixnow";
        Database db = new Database();
        PixNowApi px = new PixNowApi();
        MailServer mail = new MailServer();
        String site = new CheckoutController(db, new PagaFacilSdk(), px, mail).post(Sample.ANA);
        Checks.equal(24980L, px.charged().getLast(), "antes: o site cobra o valor certo no PixNow");
        say("site   ana        → %s · PixNow cobrou %s ✓", site, brl(px.charged().getLast()));
        String line = new B2bImportJob(db, new PagaFacilSdk(), px, mail).run(Sample.B2B_CSV.subList(0, 1)).getFirst();
        Checks.equal(399L, px.charged().getLast(), "antes: o job passa reais ao PixNow e R$ 399,70 vira 399 centavos");
        say("csv    %s · PixNow cobrou %s 💥", line, brl(px.charged().getLast()));
        say("O job passava reais para o SDK antigo e, na migração, só trocou a chamada: 399,70 virou 399 centavos.");
        say("O pedido saiu confirmado, o e-mail diz R$ 399,70 e a loja recebeu R$ 3,99.");
        Config.gateway = "pagafacil";

        section("Depois: um adaptador novo, provado pelo contrato da porta");
        Fakes.FakePaymentGateway fake = new Fakes.FakePaymentGateway();
        PagaFacilSdk pf = new PagaFacilSdk();
        PixNowApi pix = new PixNowApi();
        PixNowApi pix2 = new PixNowApi();
        PaymentGateway hasty = (token, cents) -> {                 // copiado do PagaFácil, sem pensar
            PixNowApi.Response r = pix2.cobrar(token, BigDecimal.valueOf(cents, 2).longValue());
            return new PaymentGateway.Charge(r.status() == 201
                    ? PaymentGateway.Status.APPROVED : PaymentGateway.Status.DECLINED, r.txid());
        };
        List<PaymentGatewayContract.Subject> subjects = List.of(
                new PaymentGatewayContract.Subject("Fake (dos testes)", fake, on -> fake.offline = !on,
                        () -> fake.charged.isEmpty() ? 0 : fake.charged.getLast()),
                new PaymentGatewayContract.Subject("PagaFácil", new PagaFacilPaymentAdapter(pf), pf::setOnline,
                        () -> pf.charged().getLast()),
                new PaymentGatewayContract.Subject("PixNow", new PixNowPaymentAdapter(pix), pix::setOnline,
                        () -> pix.charged().getLast()),
                new PaymentGatewayContract.Subject("PixNow apressado", hasty, pix2::setOnline,
                        () -> pix2.charged().getLast()));
        List<Long> passing = new ArrayList<>();
        for (PaymentGatewayContract.Subject s : subjects) {
            List<PaymentGatewayContract.Check> checks = PaymentGatewayContract.run(s);
            long ok = checks.stream().filter(PaymentGatewayContract.Check::passed).count();
            passing.add(ok);
            say("%-18s %d/%d%s", s.name(), ok, checks.size(), ok == checks.size() ? " ✓" : "");
            for (PaymentGatewayContract.Check c : checks) {
                if (!c.passed()) {
                    say("    ✗ %s: %s", c.name(), c.detail());
                }
            }
        }
        Checks.equal(List.of(3L, 3L, 3L, 1L), passing, "contrato: fake, PagaFácil e PixNow passam; o apressado é barrado");
        say("O apressado é barrado no build, antes de cobrar qualquer cliente.");

        section("E a troca em produção: uma linha no Wiring");
        Database db2 = new Database();
        PixNowApi live = new PixNowApi();
        CsvImportAdapter csv = new CsvImportAdapter(
                Wiring.production(db2, Wiring.gateway("pixnow", new PagaFacilSdk(), live), new MailServer()));
        List<String> pixLines = csv.run(Sample.B2B_CSV);
        for (String r : pixLines) {
            say("csv    %s", r);
        }
        Checks.equal(List.of("loja-norte · P-101 · R$ 379,80", "loja-sul · recusado", "loja-leste · P-102 · R$ 239,60"),
                pixLines, "depois: trocar o gateway não muda o resultado do CSV");
        Checks.equal(List.of(37980L, 0L, 23960L), live.charged(), "depois: o PixNow cobra os mesmos totais que o PagaFácil");
        say("PixNow cobrou: %s", live.charged().stream().map(c -> c == 0 ? "recusado" : brl(c)).toList());
        say("arquivos alterados em after/core: 0 · o site e o CSV nem souberam.");
    }

    static void scenario4_modern() {
        title("Cenário 4 — Moderno: portas como funções, desfecho selado");
        section("Cinco desfechos, dois adaptadores de entrada");
        List<String> log = new ArrayList<>();
        Checkout.Charge charge = (token, cents) -> switch (token) {
            case "tok_recusado" -> new Payment.Refused();
            case "tok_fora" -> new Payment.Down("PixNow");
            default -> new Payment.Approved("tx");
        };
        Checkout.Ports ports = Adapters.inMemory(Catalog.initialStock(), PRICES, charge, log);
        String[][] orders = {
                {"ana", "FONE:1,CAPA:1", "tok_ok"},
                {"carla", "MOCHILA:1", "tok_ok"},
                {"bruno", "CANECA:3", "tok_recusado"},
                {"diego", "FONE:1", "tok_fora"},
                {"loja-oeste", "FONE:4,CAPA:6", "tok_ok"}};
        say("%-11s %-13s %-56s %s", "", "desfecho", "HTTP", "CSV");
        List<Outcome> outcomes = new ArrayList<>();
        for (String[] o : orders) {
            Command cmd = Adapters.fromForm(Sample.form(o[0], o[1], o[2]));
            Outcome out = Checkout.place(cmd, ports);
            outcomes.add(out);
            say("%-11s %-13s %-56s %s", o[0], out.getClass().getSimpleName(), Adapters.http(out), Adapters.csv(out));
        }
        Checks.equal(List.of(new Outcome.Placed("T-1", 24980), new Outcome.OutOfStock("MOCHILA", 0, 1),
                        new Outcome.Declined(3 * 3990 + 1990), new Outcome.Unavailable("PixNow"),
                        new Outcome.NeedsReview(111900)),
                outcomes, "moderno: os cinco desfechos, com o total da ana igual ao do after");
        Checks.equal(List.of("reservou 1 FONE", "reservou 1 CAPA", "avisou ana@email.com"), log,
                "moderno: só o pedido aprovado reserva e avisa");
        say("o que o núcleo pediu às portas: %s", log);
        say("NeedsReview é a regra nova (acima de R$ 1.000 passa pelo antifraude). Ao entrar no sealed,");
        say("os dois switches sem default pararam de compilar até ganharem o caso: nenhum adaptador esquece.");

        section("Produção: a mesma função, outras lambdas");
        Database db = new Database();
        PixNowApi px = new PixNowApi();
        Checkout.Ports prod = Adapters.production(db, "pixnow", new PagaFacilSdk(), px, new MailServer());
        String ana = Adapters.http(Checkout.place(Adapters.fromForm(Sample.ANA), prod));
        Checks.equal("201 Created · pedido P-101 · R$ 249,80", ana, "moderno = after na resposta do site para a ana");
        Checks.equal(24980L, px.charged().getLast(), "moderno: o PixNow cobra o valor exato");
        say("site   ana → %s · PixNow cobrou %s", ana, brl(px.charged().getLast()));

        section("O que mudou em relação ao after");
        say("As quatro portas viraram cinco interfaces funcionais num record (Inventory se partiu em Lookup e Reserve);");
        say("o fake de teste é uma lambda escrita no próprio teste. OrderResult, com orderId null quando");
        say("recusado, virou Outcome selado: Placed tem id e total, OutOfStock tem sku, tem e quer.");
        say("O que não muda: as setas de dependência ainda apontam para dentro. Checkout não importa nada de fora.");
    }
}
