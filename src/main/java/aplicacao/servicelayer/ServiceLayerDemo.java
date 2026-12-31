package aplicacao.servicelayer;

import static aplicacao.common.Console.brl;
import static aplicacao.common.Console.say;
import static aplicacao.common.Console.section;
import static aplicacao.common.Console.title;

import aplicacao.servicelayer.after.AppCancelController;
import aplicacao.servicelayer.after.ExpireUnpaidJob;
import aplicacao.servicelayer.after.MarketplaceWebhook;
import aplicacao.servicelayer.after.OrderService;
import aplicacao.servicelayer.after.ShopAdapters;
import aplicacao.servicelayer.after.SupportCli;
import aplicacao.servicelayer.modern.Cancellations;
import aplicacao.servicelayer.modern.Cancellations.CancelOrder;
import aplicacao.servicelayer.modern.Cancellations.Command;
import aplicacao.servicelayer.modern.Cancellations.ExpireOrder;
import aplicacao.servicelayer.modern.Cancellations.Outcome;
import aplicacao.servicelayer.modern.EntryPoints;
import aplicacao.common.Checks;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Demo do Service Layer com o cancelamento de pedidos em 4 cenários.
 * Acompanhe a saída junto com docs/nivel-1/01-service-layer.html.
 */
public class ServiceLayerDemo {

    static final Actor ANA = Actor.customer("ana");
    static final Actor LEO = Actor.intern("léo");
    static final Actor MARTA = Actor.support("marta");

    public static void main(String[] args) {
        Locale.setDefault(Locale.forLanguageTag("pt-BR"));
        scenario1_before();
        scenario2_after();
        scenario3_newChannel();
        scenario4_modern();
    }

    static void scenario1_before() {
        title("Cenário 1 — Antes: três pontos de entrada, três cópias do cancelamento");
        Shop shop = Sample.shop();
        var app = new aplicacao.servicelayer.before.AppCancelController(shop);
        var job = new aplicacao.servicelayer.before.ExpireUnpaidJob(shop);
        var cli = new aplicacao.servicelayer.before.SupportCli(shop);

        section("App: a ana cancela o P-2001 (PAGO, " + brl(shop.order("P-2001").totalCents) + ")");
        say("→ %s", app.handle("P-2001", ANA));
        trace(shop);
        Checks.that(shop.order("P-2001").status == Status.CANCELADO && shop.isCharged("P-2001"),
                "antes: o app cancela o P-2001 e não estorna");
        say("💥 Cancelado e ainda cobrado: o controller não estorna. Cobrança de pedido cancelado: %s", brl(shop.chargedForCancelled()));

        section("Job: expira pedidos sem pagamento há mais de 24 h");
        var expired = job.run();
        say("→ %s", expired);
        trace(shop);
        Checks.equal(List.of("P-2002 expirado"), expired, "antes: o job expira só o P-2002 (o P-2005 está no prazo)");
        Checks.equal(3, shop.order("P-2002").reservedUnits, "antes: o job cancela o P-2002 e deixa as 3 unidades presas");
        say("💥 %d unidades do P-2002 continuam reservadas para um pedido cancelado: ninguém consegue vendê-las.", shop.stuckUnits());

        section("CLI: o estagiário léo cancela o P-2003 (ENVIADO, " + brl(shop.order("P-2003").totalCents) + ")");
        say("→ %s", cli.cancel("P-2003", LEO));
        trace(shop);
        Checks.that(shop.order("P-2003").status == Status.CANCELADO && shop.refunded("P-2003") == 89_900,
                "antes: o CLI deixa o estagiário cancelar e estornar um pedido enviado");
        say("💥 Sem checagem de permissão nem de status: o monitor está a caminho e o dinheiro já voltou (%s).", brl(shop.refunded("P-2003")));

        section("CLI: a atendente marta cancela o P-2004 com o gateway fora do ar");
        shop.failNextRefunds(1);
        say("→ %s", cli.cancel("P-2004", MARTA));
        trace(shop);
        Checks.that(shop.order("P-2004").status == Status.PAGO && shop.isCharged("P-2004")
                        && shop.emails().contains("davi: Pedido P-2004 cancelado pelo atendimento"),
                "antes: com o gateway fora, o P-2004 fica PAGO e o e-mail de cancelado já saiu");
        say("💥 O davi recebeu \"cancelado\", mas o P-2004 continua %s e cobrado: o e-mail saiu antes do resto falhar.",
                shop.order("P-2004").status);

        section("Quem faz o quê");
        say("%-34s %-6s %-6s %s", "passo", "app", "job", "cli");
        String[][] rows = {
                {"checa permissão", "✓", "—", "✗"},
                {"recusa pedido enviado", "✓", "—", "✗"},
                {"estorna se pago", "✗", "—", "✓"},
                {"libera a reserva de estoque", "✓", "✗", "✓"},
                {"grava auditoria", "✓", "✗", "✓"},
                {"usa transação", "✓", "✗", "✗"},
                {"avisa o cliente depois de gravar", "✓", "✓", "✗"},
        };
        for (String[] r : rows) {
            say("%-34s %-6s %-6s %s", r[0], r[1], r[2], r[3]);
        }
        Checks.equal(List.<Object>of(45_980L, 3, List.of("P-2003"), 1),
                List.<Object>of(shop.chargedForCancelled(), shop.stuckUnits(), shop.shippedButCancelled(), shop.lyingEmails().size()),
                "antes: R$ 459,80 cobrados, 3 unidades presas, 1 enviado cancelado, 1 e-mail mentindo");
        say("Resultado: %s cobrados de pedidos cancelados, %d unidades presas, %d pedido enviado cancelado, %d e-mail mentindo.",
                brl(shop.chargedForCancelled()), shop.stuckUnits(), shop.shippedButCancelled().size(), shop.lyingEmails().size());
    }

    static void scenario2_after() {
        title("Cenário 2 — Depois: um OrderService, e os pontos de entrada só traduzem");
        Shop shop = Sample.shop();
        OrderService service = service(shop);
        var app = new AppCancelController(service);
        var job = new ExpireUnpaidJob(service);
        var cli = new SupportCli(service);

        section("App: a ana cancela o P-2001");
        String appResult = app.handle("P-2001", ANA);
        say("→ %s", appResult);
        List<String> appTrace = trace(shop);
        Checks.equal("200 cancelado, estorno de R$ 459,80", appResult, "depois: o app cancela e estorna o P-2001");
        Checks.that(shop.order("P-2001").status == Status.CANCELADO && shop.order("P-2001").reservedUnits == 0
                        && shop.refunded("P-2001") == 45_980, "depois = antes no status e na reserva do P-2001, agora com estorno");
        Checks.equal("COMMIT", appTrace.get(appTrace.size() - 2), "depois: o e-mail sai só depois do COMMIT");
        Checks.that(appTrace.getLast().startsWith("e-mail para ana"), "depois: o último passo é o e-mail");

        section("Job");
        List<String> jobLines = job.run();
        jobLines.forEach(l -> say("→ %s", l));
        Checks.equal(List.of("P-2002 expirado, 3 unidade(s) de volta ao estoque"), jobLines,
                "depois = antes nos pedidos expirados (só o P-2002), agora liberando a reserva");
        Checks.equal(0, shop.order("P-2002").reservedUnits, "depois: o job libera as 3 unidades do P-2002");

        section("CLI: o estagiário léo tenta o P-2003; depois a marta tenta");
        String leo = cli.cancel("P-2003", "cliente pediu", LEO);
        say("léo   → %s", leo);
        String marta = cli.cancel("P-2003", "cliente pediu", MARTA);
        say("marta → %s", marta);
        shop.takeTrace();
        Checks.that(leo.contains("não pode cancelar") && marta.contains("já foi enviado"),
                "depois: o CLI barra o estagiário pela permissão e a atendente pelo status");
        Checks.that(shop.order("P-2003").status == Status.ENVIADO && shop.refunded("P-2003") == 0,
                "depois: o P-2003 enviado continua enviado e cobrado");

        section("CLI: a marta cancela o P-2004 com o gateway fora do ar, e de novo depois");
        shop.failNextRefunds(1);
        say("1ª → %s", cli.cancel("P-2004", "produto em falta", MARTA));
        List<String> failTrace = trace(shop);
        Checks.equal("ROLLBACK", failTrace.getLast(), "depois: gateway fora termina em ROLLBACK");
        Checks.that(shop.order("P-2004").status == Status.PAGO && shop.isCharged("P-2004") && shop.order("P-2004").reservedUnits == 1
                        && shop.emails().stream().noneMatch(e -> e.startsWith("davi")),
                "depois: gateway fora não muda nada e não manda e-mail");
        say("status do P-2004: %s · e-mails para o davi: %d", shop.order("P-2004").status,
                shop.emails().stream().filter(e -> e.startsWith("davi")).count());
        String retry = cli.cancel("P-2004", "produto em falta", MARTA);
        say("2ª → %s", retry);
        shop.takeTrace();
        Checks.equal("ok: P-2004 cancelado, estorno R$ 129,90, 1 unidade(s) liberada(s)", retry,
                "depois: a nova tentativa cancela o P-2004 inteiro");
        Checks.equal(List.<Object>of(0L, 0, List.of(), 0),
                List.<Object>of(shop.chargedForCancelled(), shop.stuckUnits(), shop.shippedButCancelled(), shop.lyingEmails().size()),
                "depois: nada cobrado, preso, enviado cancelado nem e-mail mentindo");

        say("Resultado: %s cobrados de pedidos cancelados, %d unidades presas, %d pedido enviado cancelado, %d e-mail mentindo.",
                brl(shop.chargedForCancelled()), shop.stuckUnits(), shop.shippedButCancelled().size(), shop.lyingEmails().size());
        say("A ordem é a mesma para todos: carregar, autorizar, Order.cancel(), estornar, liberar, salvar, auditar, COMMIT, e-mail.");
    }

    static void scenario3_newChannel() {
        title("Cenário 3 — Um quarto ponto de entrada e uma regra nova, cada um num lugar");
        Shop shop = Sample.shop();
        OrderService service = service(shop);
        var hook = new MarketplaceWebhook(service);
        var cli = new SupportCli(service);

        section("Webhook do marketplace: o comprador do P-2005 desistiu");
        String hooked = hook.onBuyerCancelled("P-2005");
        say("→ %s", hooked);
        List<String> hookTrace = trace(shop);
        Checks.equal("204", hooked, "webhook: o P-2005 é cancelado pelo serviço");
        Checks.that(hookTrace.getFirst().equals("BEGIN") && hookTrace.contains("COMMIT") && shop.order("P-2005").reservedUnits == 0
                        && shop.auditLog().contains("P-2005 cancelado por marketplace: comprador desistiu no marketplace"),
                "webhook: herda transação, estoque e auditoria do serviço");
        say("O MarketplaceWebhook tem uma chamada ao serviço e herdou transação, estoque, auditoria e e-mail.");
        String again = hook.onBuyerCancelled("P-2005");
        Checks.equal("422 P-2005 já está cancelado", again, "webhook: cancelar de novo é recusado pelo Order");
        say("de novo → %s", again);
        shop.takeTrace();

        section("Regra nova da operação: todo cancelamento precisa de motivo");
        String noReason = cli.cancel("P-2004", "  ", MARTA);
        Checks.equal("não cancelado: informe o motivo do cancelamento", noReason, "regra nova: sem motivo não cancela");
        Checks.that(shop.order("P-2004").status == Status.PAGO && shop.takeTrace().isEmpty(),
                "regra nova: a recusa vem antes de abrir transação");
        say("cli sem motivo → %s", noReason);
        say("A validação entrou no OrderService.cancel; app, job, CLI e webhook passaram a obedecer sem mudar uma linha.");

        section("Onde mora cada coisa");
        say("%-30s %s", "Order.cancel()", "regra do negócio: enviado não cancela, cancelado não cancela de novo");
        say("%-30s %s", "OrderService.cancel()", "transação, permissão, sequência dos passos, motivo obrigatório");
        say("%-30s %s", "controller, job, CLI, webhook", "ler a entrada e traduzir o resultado (HTTP, log, mensagem)");
        say("Se \"enviado não cancela\" fosse um if dentro do serviço, o Order viraria um saco de getters (modelo anêmico)");
        say("e o próximo serviço que mudasse status (devolução, troca) teria de lembrar da regra de novo.");
    }

    static void scenario4_modern() {
        title("Cenário 4 — Moderno: comandos como records e resultado selado");
        Shop shop = Sample.shop();
        Cancellations handler = new Cancellations(shop);
        List<Command> commands = List.of(
                new CancelOrder("P-2001", "pedido pelo app", ANA),
                new ExpireOrder("P-2002"),
                new ExpireOrder("P-2005"),
                new CancelOrder("P-2003", "cliente pediu", LEO),
                new CancelOrder("P-2003", "cliente pediu", MARTA),
                new CancelOrder("P-2004", "produto em falta", MARTA),
                new CancelOrder("P-9999", "teste", MARTA));
        say("%-44s %-54s %s", "comando", "resultado", "app (HTTP) · job (log) · cli");
        List<Outcome> outcomes = new ArrayList<>();
        for (Command c : commands) {
            if (c instanceof CancelOrder co && co.orderId().equals("P-2004")) {
                shop.failNextRefunds(1);
            }
            Outcome o = handler.handle(c);
            outcomes.add(o);
            say("%-44s %-54s %s · %s · %s", show(c), show(o), EntryPoints.http(o), EntryPoints.jobLine(o), EntryPoints.cli(o));
        }
        shop.takeTrace();
        Checks.equal(List.of(new Cancellations.Cancelled("P-2001", 45_980, 2), new Cancellations.Cancelled("P-2002", 0, 3)),
                outcomes.subList(0, 2), "moderno = after no P-2001 (estorno e 2 un.) e no P-2002 (3 un.)");
        Checks.equal(List.of("Rejected", "Forbidden", "Rejected", "Unavailable", "NotFound"),
                outcomes.subList(2, 7).stream().map(o -> o.getClass().getSimpleName()).toList(),
                "moderno: P-2005 no prazo, léo sem permissão, P-2003 enviado, gateway fora, P-9999 inexistente");
        Checks.that(shop.order("P-2003").status == Status.ENVIADO && shop.order("P-2004").status == Status.PAGO
                        && shop.isCharged("P-2004") && shop.order("P-2005").status == Status.AGUARDANDO_PAGAMENTO,
                "moderno: os comandos recusados não mudam nada");
        say("Recusa, permissão negada, pedido inexistente e gateway fora são valores, não exceções:");
        say("o switch de cada ponto de entrada é exaustivo, e um resultado novo não compila até os três decidirem o que mostrar.");
        boolean invalid = false;
        try {
            new CancelOrder("P-2004", "", MARTA);
        } catch (IllegalArgumentException e) {
            invalid = true;
            say("new CancelOrder(\"P-2004\", \"\", marta) → %s (o comando inválido nem chega a existir)", e.getMessage());
        }
        Checks.that(invalid, "moderno: comando sem motivo não chega a existir");
    }

    private static String show(Command c) {
        return switch (c) {
            case CancelOrder(var id, var reason, var actor) -> "CancelOrder(" + id + ", " + actor.name() + ")";
            case ExpireOrder(var id) -> "ExpireOrder(" + id + ")";
        };
    }

    private static String show(Outcome o) {
        return switch (o) {
            case Cancellations.Cancelled(var id, var refunded, var units) -> "Cancelled(estorno " + brl(refunded) + ", " + units + " un.)";
            case Cancellations.Rejected(var id, var reason) -> "Rejected(" + reason.replace(id + " ", "") + ")";
            case Cancellations.Forbidden(var id, var actor) -> "Forbidden(" + actor.name() + ")";
            case Cancellations.NotFound(var id) -> "NotFound";
            case Cancellations.Unavailable(var id, var what) -> "Unavailable(" + what + ")";
        };
    }

    static OrderService service(Shop shop) {
        var a = new ShopAdapters(shop);
        return new OrderService(a, a, a, a, a, a);
    }

    private static List<String> trace(Shop shop) {
        List<String> lines = shop.takeTrace();
        lines.forEach(l -> say("    %s", l));
        return lines;
    }
}
