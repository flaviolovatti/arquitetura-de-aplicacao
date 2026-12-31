package aplicacao.datamapper;

import static aplicacao.common.Console.brl;
import static aplicacao.common.Console.say;
import static aplicacao.common.Console.section;
import static aplicacao.common.Console.title;

import aplicacao.datamapper.after.PricingChecks;
import aplicacao.datamapper.after.ProductMapper;
import aplicacao.datamapper.after.ProductMapperV1;
import aplicacao.datamapper.before.Product;
import aplicacao.datamapper.modern.Catalog;
import aplicacao.datamapper.modern.Catalog.Digital;
import aplicacao.datamapper.modern.Catalog.Money;
import aplicacao.datamapper.modern.Catalog.Physical;
import aplicacao.common.Checks;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Demo do Data Mapper com o catálogo de produtos em 4 cenários.
 * Acompanhe a saída junto com docs/nivel-2/03-data-mapper.html.
 */
public class DataMapperDemo {

    /** O preço de venda certo de cada produto, calculado à mão a partir dos dados do Seed. */
    private static final Map<String, Long> EXPECTED = Map.of("P-1", 35_910L, "P-2", 10_450L, "P-3", 5_990L, "P-4", 19_920L);

    public static void main(String[] args) {
        Locale.setDefault(Locale.forLanguageTag("pt-BR"));
        scenario1_activeRecord();
        scenario2_migration();
        scenario3_dataMapper();
        scenario4_modern();
    }

    static void scenario1_activeRecord() {
        title("Cenário 1 — Antes: Active Record, o produto é a linha da tabela");
        Database db = Seed.catalog();
        section("Catálogo");
        Map<String, Long> prices = new LinkedHashMap<>();
        Map<String, Boolean> available = new LinkedHashMap<>();
        for (Product p : Product.all(db)) {
            prices.put(p.id(), p.salePriceCents());
            available.put(p.id(), p.isAvailable());
            say("%-4s %-20s %-9s venda %-10s %s", p.id(), p.name(), p.kind(), brl(p.salePriceCents()), p.isAvailable() ? "disponível" : "esgotado");
        }
        Checks.equal(EXPECTED, prices, "antes: no esquema v1 os 4 preços de venda estão certos");
        Checks.equal(Map.of("P-1", true, "P-2", false, "P-3", false, "P-4", false), available,
                "antes: os digitais aparecem esgotados (stock nulo virou 0)");
        say("💥 Os dois produtos digitais aparecem esgotados: stock é nulo na tabela, e o Active Record só conhece a linha.");
        say("   O objeto tem estoque, peso e link de download, sirvam ou não para o tipo de produto.");

        section("Testando a regra de preço");
        var report = aplicacao.datamapper.before.PricingChecks.run();
        report.checks().forEach(c -> say("%s %s", c.ok() ? "✓" : "✗", c.name()));
        Checks.equal(List.of(true, true, false, true), report.checks().stream().map(c -> c.ok()).toList(),
                "antes: só o teste do e-book falha");
        Checks.equal(6, report.queries(), "antes: testar a regra de preço custa 6 idas ao banco");
        say("💥 %d idas ao banco para testar uma conta: não existe Product sem linha.", report.queries());
        say("💥 E o teste do e-book falha: o defeito não está na conta, está no formato do objeto, que é o da tabela.");
    }

    static void scenario2_migration() {
        title("Cenário 2 — Antes: a migração de esquema chega na regra de preço");
        Database db = Seed.catalog();
        Seed.migrate(db);
        say("%s", db.log().get(0));
        say("colunas agora: %s", db.columns("products"));

        section("O mesmo catálogo, sem nenhum erro");
        int wrong = 0;
        for (Product p : Product.all(db)) {
            long expected = EXPECTED.get(p.id());
            boolean ok = p.salePriceCents() == expected;
            if (!ok) {
                wrong++;
            }
            say("%-4s %-20s venda %-10s %s", p.id(), p.name(), brl(p.salePriceCents()), ok ? "" : "💥 deveria ser " + brl(expected));
        }
        Checks.equal(3, wrong, "antes: a migração zera o preço e erra 3 de 4 vendas, sem erro");
        say("💥 %d de 4 preços errados: getOrDefault(\"price\", 0) leu zero, e o piso da margem virou o preço.", wrong);
        say("   O mouse escapou por sorte: o piso já era o preço dele.");

        section("E o save() ainda escreve o esquema velho");
        db.resetStats();
        Product keyboard = Product.find(db, "P-1");
        keyboard.setPromoPct(20);
        keyboard.save();
        String update = db.log().get(1);
        Checks.that(update.contains("price=0.0"), "antes: o save() regrava a coluna price com 0.0");
        Checks.that(db.columns("products").contains("price"), "antes: a coluna price apagada pela migração voltou");
        say("%s", update);
        say("💥 A coluna price voltou, com 0.0. Para consertar, é preciso abrir Product.java, a classe com a regra de preço.");
    }

    static void scenario3_dataMapper() {
        title("Cenário 3 — Depois: domínio sem banco e um ProductMapper");
        section("A regra testada com new");
        List<PricingChecks.Check> checks = PricingChecks.run();
        checks.forEach(c -> say("%s %s", c.ok() ? "✓" : "✗", c.name()));
        Checks.that(checks.stream().allMatch(PricingChecks.Check::ok), "depois: as 5 verificações da regra passam, e-book incluído");
        Checks.equal(5, checks.size(), "depois: 5 verificações da regra de preço");
        say("%d verificações, 0 idas ao banco.", checks.size());

        section("Catálogo pelo mapper (esquema v1)");
        Database db = Seed.catalog();
        ProductMapper v1 = new ProductMapperV1(db);
        var fromV1 = v1.findAll();
        printAfter(fromV1);
        Checks.equal(EXPECTED, prices(fromV1), "depois = antes nos 4 preços de venda (esquema v1)");
        Checks.equal(List.of(true, false, true, true), fromV1.stream().map(p -> p.isAvailable()).toList(),
                "depois: os digitais ficam disponíveis, só o mouse esgotado");
        say("Físico e digital são classes diferentes; o mapper decide qual criar pela coluna kind.");

        section("A mesma migração");
        Seed.migrate(db);
        boolean loud = false;
        try {
            v1.findAll();
        } catch (NullPointerException e) {
            loud = true;
            say("ProductMapperV1.findAll() → NullPointerException: a coluna price não existe mais");
        }
        say("A falha é alta e fica na borda, no primeiro teste do mapper. Muda-se readPrice e writePrice:");
        Checks.that(loud, "depois: o mapper v1 falha alto no esquema v2, em vez de ler preço zero");
        ProductMapper v2 = new ProductMapper(db);
        var fromV2 = v2.findAll();
        printAfter(fromV2);
        Checks.equal(EXPECTED, prices(fromV2), "depois: a migração não muda nenhum preço de venda");

        section("Mudar a promoção e gravar");
        db.resetStats();
        var keyboard = v2.find("P-1").orElseThrow();
        keyboard.changePromo(20);
        v2.update(keyboard);
        String update = db.log().get(1);
        Checks.that(update.contains("price_cents=39900") && !update.contains("price="), "depois: o update grava só o esquema v2");
        long reread = v2.find("P-1").orElseThrow().salePriceCents();
        Product beforeKeyboard = Product.find(Seed.catalog(), "P-1");
        beforeKeyboard.setPromoPct(20);
        Checks.equal(beforeKeyboard.salePriceCents(), reread, "depois = antes no preço do teclado com 20% de promoção");
        say("%s", update);
        say("P-1 relido → venda %s", brl(reread));
        say("Arquivos que a migração tocou: ProductMapper.java (2 métodos).");
        say("Product, PhysicalProduct, DigitalProduct e PricingChecks: intactos.");
    }

    static void scenario4_modern() {
        title("Cenário 4 — Moderno: records selados e o mapeamento como funções");
        Database db = Seed.catalog();
        Seed.migrate(db);
        Catalog.Table<Catalog.Product> products = new Catalog.Table<>(db, Catalog.PRODUCTS);

        section("Tabela única, tipos separados");
        Map<String, Long> modernPrices = new LinkedHashMap<>();
        Map<String, Boolean> modernAvailable = new LinkedHashMap<>();
        for (Catalog.Product p : products.findAll()) {
            modernPrices.put(p.id(), p.salePrice().cents());
            modernAvailable.put(p.id(), Catalog.available(p));
            String detail = switch (p) {
                case Physical ph -> "estoque " + ph.stock() + ", " + ph.weightGrams() + " g";
                case Digital d -> d.downloadUrl();
            };
            say("%-4s %-20s venda %-10s %-11s %s", p.id(), p.name(), brl(p.salePrice().cents()),
                    Catalog.available(p) ? "disponível" : "esgotado", detail);
        }

        Checks.equal(EXPECTED, modernPrices, "moderno = after nos 4 preços de venda");
        Checks.equal(Map.of("P-1", true, "P-2", false, "P-3", true, "P-4", true), modernAvailable,
                "moderno = after na disponibilidade");

        section("Ida e volta");
        db.resetStats();
        products.insert(new Digital("P-6", "Planilha de custos", new Money(1_990, "BRL"), new Money(0, "BRL"), 0, "https://loja/dl/planilha"));
        var back = products.find("P-6").orElseThrow();
        say("%s", db.log().get(0));
        say("find(\"P-6\") → %s %s, venda %s, %s", back.getClass().getSimpleName(), back.id(), brl(back.salePrice().cents()),
                ((Digital) back).downloadUrl());
        boolean same = back.equals(new Digital("P-6", "Planilha de custos",
                new Money(1_990, "BRL"), new Money(0, "BRL"), 0, "https://loja/dl/planilha"));
        Checks.that(same, "moderno: gravar e reler devolve um record igual ao original");
        say("igual ao original? %s (records comparam por valor)", same);

        section("Um kind que o código não conhece");
        Seed.insertGiftCard(db);
        String refused = null;
        try {
            products.findAll();
        } catch (IllegalStateException e) {
            refused = e.getMessage();
            say("findAll() → %s", e.getMessage());
        }
        Checks.equal("kind desconhecido em P-5: GIFT_CARD", refused, "moderno: kind desconhecido é recusado na leitura");
        say("No Active Record, o vale-presente entraria como um produto qualquer, \"esgotado\" e sem erro.");
        say("Aqui a leitura recusa na borda. E na escrita, o switch sobre o sealed não tem default:");
        say("um GiftCard novo em permits não compila até o mapper saber gravá-lo.");
    }

    private static Map<String, Long> prices(List<aplicacao.datamapper.after.Product> all) {
        Map<String, Long> out = new LinkedHashMap<>();
        all.forEach(p -> out.put(p.id(), p.salePriceCents()));
        return out;
    }

    private static void printAfter(List<aplicacao.datamapper.after.Product> all) {
        for (var p : all) {
            say("%-4s %-20s %-15s venda %-10s %s", p.id(), p.name(), p.getClass().getSimpleName(), brl(p.salePriceCents()),
                    p.isAvailable() ? "disponível" : "esgotado");
        }
    }
}
