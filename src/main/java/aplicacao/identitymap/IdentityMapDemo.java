package aplicacao.identitymap;

import static aplicacao.common.Console.say;
import static aplicacao.common.Console.section;
import static aplicacao.common.Console.title;

import aplicacao.identitymap.after.CustomerMapper;
import aplicacao.identitymap.after.GlobalCustomerMapper;
import aplicacao.identitymap.after.IdentityMap;
import aplicacao.identitymap.modern.Customers;
import aplicacao.identitymap.modern.Session;
import aplicacao.common.Checks;

import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Demo do Identity Map com um checkout que carrega o mesmo cliente por três caminhos, em 4 cenários.
 * Acompanhe a saída junto com docs/nivel-2/04-identity-map.html.
 */
public class IdentityMapDemo {

    private static final String ID = Seed.CUSTOMER;

    public static void main(String[] args) {
        Locale.setDefault(Locale.forLanguageTag("pt-BR"));
        scenario1_before();
        scenario2_after();
        scenario3_scope();
        scenario4_modern();
    }

    static void scenario1_before() {
        title("Cenário 1 — Antes: cada find é um SELECT e um objeto novo");
        Database db = Seed.database();
        var customers = new aplicacao.identitymap.before.CustomerMapper(db);

        section("Tela \"pedidos recentes\" da cliente-7");
        List<Order> recent = new OrderMapper(db, customers).recentOf(ID);
        Checks.equal(List.of(5, 5, 5), List.of(recent.size(), db.selectsOn("customers"), distinct(recent)),
                "antes: 5 pedidos, 5 SELECT e 5 cópias da mesma cliente");
        say("%d pedidos, %d SELECT em customers, %d objetos Customer diferentes para a mesma Ana",
                recent.size(), db.selectsOn("customers"), distinct(recent));
        say("💥 Cada pedido trouxe a sua cópia do cliente: %d consultas para ler a mesma linha %d vezes.",
                db.selectsOn("orders") + db.selectsOn("customers"), recent.size());

        section("Checkout do P-2001: novo endereço + 150 pontos");
        db.resetStats();
        CheckoutRequest.Outcome out = CheckoutRequest.run(db, customers, "P-2001", Seed.NEW_ADDRESS, 150);
        db.log().forEach(l -> say("  %s", l));
        Checks.equal(3, db.selectsOn("customers"), "antes: 3 caminhos, 3 SELECT da mesma linha");
        Checks.equal(3, out.distinctObjects(), "antes: 3 objetos para a mesma cliente na requisição");
        Checks.that(!out.fraud().approved(), "antes: o antifraude leu a cópia velha e mandou para revisão");
        say("pedido, fidelidade e antifraude: %d SELECT em customers, %d objetos; pedido == fidelidade? %s",
                db.selectsOn("customers"), out.distinctObjects(), out.loaded().get(0) == out.loaded().get(1));
        say("antifraude → %s", out.fraud().reason());
        say("💥 O antifraude leu outro objeto, que não sabe do endereço novo: o pedido foi para revisão manual.");
        Map<String, Object> row = customerRow(db);
        Checks.equal(List.of(Seed.NEW_ADDRESS, Seed.POINTS), List.of(row.get("address"), row.get("points")),
                "antes: o último save apagou os 150 pontos da fidelidade");
        say("banco no fim: %s, %s pontos (deveria ter %d)", row.get("address"), row.get("points"), Seed.POINTS + 150);
        say("💥 A fidelidade gravou 1.350 com o endereço antigo; o checkout gravou o endereço novo com os 1.200 que leu.");
        say("Os 150 pontos sumiram dentro da própria requisição, sem concorrência nenhuma.");
    }

    static void scenario2_after() {
        title("Cenário 2 — Depois: um Identity Map por requisição dentro do mapper");
        Database db = Seed.database();

        section("Tela \"pedidos recentes\"");
        IdentityMap<Customer> map = new IdentityMap<>();
        List<Order> recent = new OrderMapper(db, new CustomerMapper(db, map)).recentOf(ID);
        Checks.equal(List.of(1, 1, 1), List.of(db.selectsOn("customers"), distinct(recent), map.size()),
                "depois: mesma linha → 1 SELECT, 1 instância, 1 entrada no mapa");
        Database beforeDb = Seed.database();
        List<Order> beforeRecent = new OrderMapper(beforeDb,
                new aplicacao.identitymap.before.CustomerMapper(beforeDb)).recentOf(ID);
        Checks.equal(summary(beforeRecent), summary(recent), "depois = antes nos pedidos recentes e nos dados da cliente");
        say("%d pedidos, %d SELECT em customers, %d objeto Customer (mapa com %d entrada)",
                recent.size(), db.selectsOn("customers"), distinct(recent), map.size());

        section("O mesmo checkout do P-2001");
        db.resetStats();
        IdentityMap<Customer> request = new IdentityMap<>();
        CheckoutRequest.Outcome out = CheckoutRequest.run(db, new CustomerMapper(db, request), "P-2001", Seed.NEW_ADDRESS, 150);
        db.log().forEach(l -> say("  %s", l));
        Checks.equal(1, db.selectsOn("customers"), "depois: os 3 caminhos fazem 1 SELECT só");
        Checks.that(out.loaded().get(0) == out.loaded().get(1) && out.loaded().get(1) == out.loaded().get(2),
                "depois: pedido, fidelidade e antifraude recebem a mesma instância");
        Checks.that(out.fraud().approved(), "depois: o antifraude vê o endereço novo e aprova");
        say("%d SELECT em customers, %d objeto; pedido == fidelidade == antifraude? %s",
                db.selectsOn("customers"), out.distinctObjects(),
                out.loaded().get(0) == out.loaded().get(1) && out.loaded().get(1) == out.loaded().get(2));
        say("antifraude → %s", out.fraud().reason());
        Map<String, Object> row = customerRow(db);
        Checks.equal(List.of(Seed.NEW_ADDRESS, Seed.POINTS + 150), List.of(row.get("address"), row.get("points")),
                "depois: o banco guarda o endereço novo e os 150 pontos");
        say("banco no fim: %s, %s pontos", row.get("address"), row.get("points"));
        say("As duas mudanças moram no mesmo objeto, então qualquer save grava as duas.");
        say("Os %d UPDATE iguais são o próximo problema: o Unit of Work (05) usa este mapa para gravar só o que mudou, uma vez.",
                db.updatesOn("customers"));
    }

    static void scenario3_scope() {
        title("Cenário 3 — O escopo do mapa: por requisição, não da aplicação");
        section("Mapa estático, vivendo entre requisições");
        Database db = Seed.database();
        GlobalCustomerMapper.clearForDemo();
        Customer r1 = new GlobalCustomerMapper(db).find(ID);
        say("requisição 1: carrega a Ana → %d pontos (%d SELECT)", r1.points(), db.selectsOn("customers"));
        backofficeReversal(db);
        say("backoffice (outro processo): estorna os pontos por fraude → banco: %s pontos", customerRow(db).get("points"));
        db.resetStats();
        var mapper = new GlobalCustomerMapper(db);
        Customer r2 = mapper.find(ID);
        say("requisição 2: carrega a Ana → %d pontos (%d SELECT: veio do mapa)", r2.points(), db.selectsOn("customers"));
        r2.addPoints(50);
        mapper.save(r2);
        Checks.that(r1 == r2 && db.selectsOn("customers") == 0, "mapa global: a requisição 2 recebe o objeto da 1, sem SELECT");
        Checks.equal(Seed.POINTS + 50, customerRow(db).get("points"), "mapa global: o estorno do backoffice foi desfeito");
        say("requisição 2 credita 50 e salva → banco: %s pontos", customerRow(db).get("points"));
        say("💥 O mapa global não viu o estorno, mostrou 1.200 e gravou 1.250: o estorno do backoffice foi desfeito.");

        section("Memória: 2.000 requisições, cada uma de um cliente");
        GlobalCustomerMapper.clearForDemo();
        int largestPerRequest = 0;
        for (int i = 1; i <= Seed.CUSTOMERS; i++) {
            new GlobalCustomerMapper(db).find("cliente-" + i);
            IdentityMap<Customer> m = new IdentityMap<>();   // nasce com a requisição...
            new CustomerMapper(db, m).find("cliente-" + i);
            largestPerRequest = Math.max(largestPerRequest, m.size());
        }                                                     // ...e sai de escopo com ela
        Checks.equal(Seed.CUSTOMERS, GlobalCustomerMapper.cached(), "mapa global: guarda todos os clientes já vistos");
        Checks.equal(1, largestPerRequest, "mapa por requisição: no máximo 1 entrada");
        say("mapa estático: %d clientes guardados, e crescendo a cada cliente novo", GlobalCustomerMapper.cached());
        say("mapa por requisição: no máximo %d entrada, descartada no fim de cada requisição", largestPerRequest);

        section("Mapa por requisição, mesmo roteiro");
        Database db2 = Seed.database();
        new CustomerMapper(db2, new IdentityMap<>()).find(ID);
        backofficeReversal(db2);
        var m2 = new CustomerMapper(db2, new IdentityMap<>());
        Customer fresh = m2.find(ID);
        say("requisição 2 com mapa novo: lê %d pontos do banco", fresh.points());
        Checks.equal(0, fresh.points(), "mapa por requisição: a requisição 2 lê o estorno do banco");
        fresh.addPoints(50);
        m2.save(fresh);
        Checks.equal(50, customerRow(db2).get("points"), "mapa por requisição: o estorno foi respeitado");
        say("credita 50 e salva → banco: %s pontos. O estorno foi respeitado.", customerRow(db2).get("points"));
        say("O Identity Map garante identidade dentro de uma sessão; entre sessões, quem manda é o banco.");
    }

    static void scenario4_modern() {
        title("Cenário 4 — Moderno: chave tipada, records e sessão com try-with-resources");
        Database db = Seed.database();
        Session held;
        section("O checkout com Session e Customer como record");
        try (Session session = Session.open()) {
            held = session;
            Customers customers = new Customers(db, session);
            Customers.Customer first = customers.find(ID);                        // o pedido traz o cliente
            customers.update(ID, c -> c.withAddress(Seed.NEW_ADDRESS));            // checkout
            customers.update(ID, c -> c.addPoints(150));                           // fidelidade
            Customers.Customer seen = customers.find(ID);                         // antifraude
            Checks.equal(List.of(1, 2, 1), List.of(db.selectsOn("customers"), db.updatesOn("customers"), session.size()),
                    "moderno: 1 SELECT, 2 UPDATE e 1 chave na sessão");
            Checks.equal(new Customers.Customer(ID, "Ana Souza", Seed.NEW_ADDRESS, Seed.POINTS + 150), seen,
                    "moderno = after: o antifraude vê endereço novo e 1350 pontos");
            Checks.equal(List.of(Seed.OLD_ADDRESS, Seed.POINTS), List.of(first.address(), first.points()),
                    "moderno: o record lido antes não muda por baixo");
            say("%d SELECT em customers, %d UPDATE, sessão com %d chave", db.selectsOn("customers"),
                    db.updatesOn("customers"), session.size());
            say("antifraude lê: %s, %d pontos", seen.address(), seen.points());
            say("banco no fim: %s, %s pontos", customerRow(db).get("address"), customerRow(db).get("points"));
            Checks.equal(List.of(Seed.NEW_ADDRESS, Seed.POINTS + 150),
                    List.of(customerRow(db).get("address"), customerRow(db).get("points")), "moderno = after no banco no fim");
            say("O record lido no começo continua dizendo %s, %d pontos: com imutáveis, uma referência", first.address(), first.points());
            say("antiga é um valor antigo, não um objeto que mudou por baixo. A versão atual mora no mapa.");
        }

        section("Chave tipada");
        var k1 = new Session.Key<>(Customers.Customer.class, "42");
        var k2 = new Session.Key<>(Order.class, "42");
        Checks.that(!k1.equals(k2), "moderno: cliente 42 e pedido 42 são chaves diferentes");
        say("Key(Customer, \"42\").equals(Key(Order, \"42\")) → %s", k1.equals(k2));
        Map<String, Object> raw = new HashMap<>();
        raw.put("42", new Customers.Customer("42", "Bia", "Rua B, 2", 0));
        try {
            Order o = (Order) raw.get("42");
            say("%s", o);
        } catch (ClassCastException e) {
            say("💥 Map<String, Object> com cliente e pedido \"42\": ClassCastException ao pedir o pedido");
        }

        section("Depois do close()");
        boolean closed = false;
        try {
            new Customers(db, held).find(ID);
        } catch (IllegalStateException e) {
            closed = true;
            say("usar a sessão da requisição anterior → %s", e.getMessage());
        }
        Checks.that(closed, "moderno: a sessão fechada recusa uso depois do close()");
        say("O escopo deixa de ser uma convenção: o try-with-resources abre e fecha o mapa junto com a requisição.");
    }

    private static void backofficeReversal(Database db) {
        db.update("customers", "id = '" + ID + "'", r -> r.get("id").equals(ID), Map.of("points", 0));
    }

    private static Map<String, Object> customerRow(Database db) {
        return db.select("customers", "id = '" + ID + "'", r -> r.get("id").equals(ID)).get(0);
    }

    private static List<String> summary(List<Order> orders) {
        return orders.stream().map(o -> o.id() + " " + o.totalCents() + " " + o.shipTo() + " "
                + o.customer().name() + " " + o.customer().address() + " " + o.customer().points()).toList();
    }

    private static int distinct(List<Order> orders) {
        Set<Customer> s = Collections.newSetFromMap(new IdentityHashMap<>());
        orders.forEach(o -> s.add(o.customer()));
        return s.size();
    }
}
