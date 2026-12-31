package aplicacao.unitofwork;

import static aplicacao.common.Console.brl;
import static aplicacao.common.Console.say;
import static aplicacao.common.Console.section;
import static aplicacao.common.Console.title;

import aplicacao.unitofwork.Sample.Line;
import aplicacao.unitofwork.after.CheckoutService;
import aplicacao.unitofwork.after.Loader;
import aplicacao.unitofwork.after.LoyaltyAccount;
import aplicacao.unitofwork.after.Order;
import aplicacao.unitofwork.after.StockItem;
import aplicacao.unitofwork.after.UnitOfWork;
import aplicacao.unitofwork.before.MarketplaceImport;
import aplicacao.unitofwork.modern.Checkout;
import aplicacao.unitofwork.modern.Checkout.TxResult;
import aplicacao.common.Checks;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Demo do Unit of Work com o fechamento de um pedido em 4 cenários.
 * Acompanhe a saída junto com docs/nivel-2/05-unit-of-work.html.
 */
public class UnitOfWorkDemo {

    private static final String C = Sample.CUSTOMER;
    private static final String P = Sample.ORDER;

    public static void main(String[] args) {
        Locale.setDefault(Locale.forLanguageTag("pt-BR"));
        scenario1_before();
        scenario2_after();
        scenario3_tracking();
        scenario4_modern();
    }

    static void scenario1_before() {
        title("Cenário 1 — Antes: cada repositório grava na hora");
        say("P-2001 da %s: %d itens, %s → %d pontos", C, Sample.LINES.size(), brl(Sample.total(Sample.LINES)), Sample.total(Sample.LINES) / 100);

        section("Sem falha");
        Database db = Sample.database();
        new aplicacao.unitofwork.before.CheckoutService(db, new Mailer()).close(C, P, Sample.LINES);
        printWrites(db);
        Checks.equal(13, db.writes(), "antes: fechar o pedido custa 13 escritas");
        Checks.equal(5L, db.log().stream().filter(l -> !l.startsWith("SELECT") && l.contains(" orders ")).count(),
                "antes: o pedido é escrito 5 vezes");
        Checks.equal("consistente: tudo aconteceu", Sample.consistency(db), "antes: sem falha, o fechamento fica consistente");
        say("%d escritas, cada uma com o próprio commit. O pedido foi escrito 5 vezes: INSERT com total 0,", db.writes());
        say("um UPDATE de total por item e mais um para o status.");

        section("Com falha: o UPDATE de pontos estoura (lock wait timeout)");
        Database db2 = Sample.database();
        db2.failOn("loyalty");
        Mailer mailer = new Mailer();
        try {
            new aplicacao.unitofwork.before.CheckoutService(db2, mailer).close(C, P, Sample.LINES);
        } catch (DbException e) {
            say("exceção: %s", e.getMessage());
        }
        Checks.equal(12, db2.writes(), "antes: a falha nos pontos vem na 12ª escrita");
        Checks.that(Sample.consistency(db2).startsWith("💥 inconsistente"), "antes: a falha nos pontos deixa o fechamento pela metade");
        Checks.equal(List.of(C + ": Pedido " + P + " confirmado"), mailer.sent(), "antes: o e-mail saiu mesmo com a falha");
        say("%d escritas tentadas, %d já gravadas e sem volta", db2.writes(), db2.writes() - 1);
        say("estado: %s", Sample.state(db2));
        say("%s", Sample.consistency(db2));
        say("💥 e-mail enviado: %s", mailer.sent());
        say("Alguém vai ter que achar o P-2001 à mão, creditar os pontos e apagar o carrinho.");

        section("A importação do marketplace grava os itens primeiro");
        Database db3 = Sample.database();
        String fk = null;
        try {
            new MarketplaceImport(db3).importOrder(C, P, Sample.LINES);
        } catch (DbException e) {
            fk = e.getMessage();
            say("💥 %s", e.getMessage());
        }
        Checks.that(fk != null && fk.startsWith("FK violada"), "antes: gravar o item antes do pedido viola a FK");
        say("A ordem das escritas é a ordem das chamadas: quem chama precisa saber que o pedido vem antes do item.");
    }

    static void scenario2_after() {
        title("Cenário 2 — Depois: a UnitOfWork junta tudo e grava no commit");
        section("Sem falha");
        Database db = Sample.database();
        int n = new CheckoutService(db, new Mailer()).close(C, P, Sample.LINES);
        printWrites(db);
        Checks.equal(9, n, "depois: 9 escritas numa transação");
        Checks.equal(rows(closedBefore()), rows(db), "depois = antes nas linhas gravadas sem falha");
        Checks.equal(1L, db.log().stream().filter(l -> l.startsWith("INSERT INTO orders ")).count()
                        + db.log().stream().filter(l -> l.startsWith("UPDATE orders ")).count(),
                "depois: o pedido é escrito uma vez só");
        say("%d escritas numa transação (antes: 13). O pedido vai uma vez, já com total e status FECHADO.", n);
        say("estado: %s", Sample.state(db));

        section("Com falha: o mesmo UPDATE de pontos estoura");
        Database db2 = Sample.database();
        db2.failOn("loyalty");
        try {
            new CheckoutService(db2, new Mailer()).close(C, P, Sample.LINES);
        } catch (DbException e) {
            say("exceção: %s", e.getMessage());
        }
        printWrites(db2);
        Checks.equal("consistente: nada aconteceu", Sample.consistency(db2), "depois: tudo ou nada, a falha desfaz tudo");
        Checks.equal(rows(Sample.database()), rows(db2), "depois: após o ROLLBACK o banco é o do começo");
        say("estado: %s", Sample.state(db2));
        say("%s. O cliente pode tentar de novo: nada ficou pela metade.", Sample.consistency(db2));

        section("Itens registrados antes do pedido, como na importação");
        Database db3 = Sample.database();
        new CheckoutService(db3, new Mailer()).importItemsFirst(C, P, Sample.LINES);
        Checks.equal(List.of("BEGIN", "INSERT INTO orders ('" + P + "')"),
                db3.log().stream().filter(l -> !l.startsWith("SELECT")).limit(2).toList(),
                "depois: o commit grava o pedido antes dos itens");
        Checks.equal(rows(closedBefore()), rows(db3), "depois: registrar os itens primeiro dá o mesmo resultado");
        db3.log().stream().filter(l -> !l.startsWith("SELECT")).limit(3).forEach(l -> say("  %s", l));
        say("  ...");
        say("O commit ordena pelas chaves estrangeiras: orders antes de order_items, não importa a ordem do registro.");
    }

    static void scenario3_tracking() {
        title("Cenário 3 — Uma escrita por objeto, e o que a unidade não vê");
        Database db = Sample.database();
        UnitOfWork uow = new UnitOfWork(db);
        Loader load = new Loader(db, uow);
        Order order = new Order(P, C);
        uow.registerNew(order);
        for (Line l : Sample.LINES) {
            uow.registerNew(order.add(l));
            uow.registerDirty(order);
        }
        StockItem a = load.stock("SKU-1");
        a.take(1);
        StockItem b = load.stock("SKU-1");
        b.take(1);
        Checks.that(a == b, "unidade: carregar SKU-1 duas vezes devolve o mesmo objeto");
        Checks.equal(1L, db.log().stream().filter(l -> l.startsWith("SELECT")).count(), "unidade: SKU-1 carregado com 1 SELECT");
        say("load.stock(\"SKU-1\") duas vezes → o mesmo objeto? %s (%d SELECT)", a == b,
                db.log().stream().filter(l -> l.startsWith("SELECT")).count());
        LoyaltyAccount byHand = new LoyaltyAccount(C, Sample.POINTS);
        byHand.credit(50);
        say("conta de pontos criada à mão, credit(50), sem registro");
        say("antes do commit: %s", uow.summary());
        int n = uow.commit();
        printWrites(db);
        Checks.equal(5, n, "unidade: 5 escritas, uma por objeto");
        Checks.equal(Sample.total(Sample.LINES), db.peek("orders", P).orElseThrow().get("total_cents"),
                "unidade: o pedido entra com o total final");
        Checks.equal(8, db.peek("stock", "SKU-1").orElseThrow().get("qty"), "unidade: o snapshot pega a mudança sem registerDirty");
        Checks.equal(Sample.POINTS, db.peek("loyalty", C).orElseThrow().get("points"),
                "unidade: a conta criada à mão não é vista e a mudança se perde");
        say("%d escritas. O pedido entrou uma vez, com o total final, apesar dos 3 registerDirty.", n);
        say("SKU-1: 10 → %s numa escrita só, e ninguém chamou registerDirty: o snapshot mostrou a mudança.",
                db.peek("stock", "SKU-1").orElseThrow().get("qty"));
        say("💥 pontos no banco: %s. A conta criada à mão não passou pelo Loader nem por registerDirty:",
                db.peek("loyalty", C).orElseThrow().get("points"));
        say("a unidade não sabe que ela existe, e a mudança se perde em silêncio.");
    }

    static void scenario4_modern() {
        title("Cenário 4 — Moderno: mudanças como dados e efeitos depois do COMMIT");
        section("Clássico: o e-mail sai antes do commit");
        Database db = Sample.database();
        db.failOn("loyalty");
        Mailer mailer = new Mailer();
        try {
            new CheckoutService(db, mailer).closeAndNotify(C, P, Sample.LINES);
        } catch (DbException e) {
            say("exceção: %s → ROLLBACK", e.getMessage());
        }
        Checks.that(db.peek("orders", P).isEmpty() && mailer.sent().size() == 1,
                "clássico: o ROLLBACK desfaz o pedido, mas o e-mail já saiu");
        say("estado: %s", Sample.state(db));
        say("💥 e-mail enviado: %s, para um pedido que não existe.", mailer.sent());

        section("Moderno: o plano de mudanças");
        Database db2 = Sample.database();
        Mailer mailer2 = new Mailer();
        TxResult ok = Checkout.close(db2, mailer2, C, P, Sample.LINES);
        say("%s", headline(ok));
        if (ok instanceof TxResult.Committed(var applied)) {
            applied.forEach(c -> say("  %s", Checkout.describe(c)));
        }
        Checks.that(ok instanceof TxResult.Committed(var applied) && applied.size() == 9, "moderno: 9 mudanças aplicadas");
        Checks.equal(rows(closedBefore()), rows(db2), "moderno = antes nas linhas gravadas sem falha");
        Checks.equal(List.of(C + ": Pedido " + P + " confirmado"), mailer2.sent(), "moderno: 1 e-mail, depois do COMMIT");
        say("e-mails depois do COMMIT: %s", mailer2.sent());

        section("Moderno com a falha nos pontos");
        Database db3 = Sample.database();
        db3.failOn("loyalty");
        Mailer mailer3 = new Mailer();
        TxResult failed = Checkout.close(db3, mailer3, C, P, Sample.LINES);
        Checks.that(failed instanceof TxResult.RolledBack(var reason, var discarded, var reached) && reached,
                "moderno: a falha nos pontos vira RolledBack depois do BEGIN");
        Checks.equal(rows(Sample.database()), rows(db3), "moderno: após a falha o banco é o do começo");
        Checks.that(mailer3.sent().isEmpty(), "moderno: sem COMMIT, nenhum e-mail");
        say("%s", headline(failed));
        say("estado: %s", Sample.state(db3));
        say("e-mails: %d. O afterCommit só roda se o COMMIT aconteceu.", mailer3.sent().size());

        section("Moderno: a regra recusa antes do BEGIN");
        Database db4 = Sample.database();
        List<Line> six = List.of(new Line("SKU-1", "teclado", 1, 24_990), new Line("SKU-3", "monitor", 6, 129_900));
        TxResult refused = Checkout.close(db4, new Mailer(), C, "P-2002", six);
        Checks.that(refused instanceof TxResult.RolledBack(var reason, var discarded, var reached) && !reached,
                "moderno: a regra recusa sem abrir transação");
        Checks.equal(0, db4.writes(), "moderno: a recusa não escreve nada");
        say("%s", headline(refused));
        say("%d escritas e nenhum BEGIN: a regra roda inteira antes de o banco ser tocado.", db4.writes());
    }

    private static String headline(TxResult r) {
        return switch (r) {
            case TxResult.Committed(var applied) -> "Committed: " + applied.size() + " mudanças aplicadas";
            case TxResult.RolledBack(var reason, var discarded, var reached) ->
                    "RolledBack(" + reason + "): " + discarded.size() + " mudanças descartadas"
                            + (reached ? ", depois do BEGIN" : ", sem abrir transação");
        };
    }

    /** O fechamento sem falha pelo código do antes, como referência. */
    private static Database closedBefore() {
        Database ref = Sample.database();
        new aplicacao.unitofwork.before.CheckoutService(ref, new Mailer()).close(C, P, Sample.LINES);
        return ref;
    }

    /** As linhas que o fechamento toca, para comparar dois bancos por valor. */
    private static List<Object> rows(Database db) {
        List<Object> out = new ArrayList<>();
        out.add(db.peek("orders", P));
        out.add(db.count("order_items"));
        Sample.LINES.forEach(l -> out.add(db.peek("order_items", P + "/" + l.sku())));
        Sample.LINES.forEach(l -> out.add(db.peek("stock", l.sku())));
        out.add(db.peek("loyalty", C));
        out.add(db.peek("carts", C));
        return out;
    }

    /** O log sem os SELECTs, que só atrapalham a leitura das escritas. */
    private static void printWrites(Database db) {
        long selects = db.log().stream().filter(l -> l.startsWith("SELECT")).count();
        db.log().stream().filter(l -> !l.startsWith("SELECT")).forEach(l -> say("  %s", l));
        say("  (+ %d SELECTs)", selects);
    }
}
