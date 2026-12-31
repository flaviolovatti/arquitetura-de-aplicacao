package aplicacao.optimisticlock;

import static aplicacao.common.Console.brl;
import static aplicacao.common.Console.say;
import static aplicacao.common.Console.section;
import static aplicacao.common.Console.title;

import aplicacao.common.Checks;
import aplicacao.optimisticlock.after.EditProductService;
import aplicacao.optimisticlock.after.EditProductService.MergeConflictException;
import aplicacao.optimisticlock.after.EditProductService.OnConflict;
import aplicacao.optimisticlock.after.OptimisticLockException;
import aplicacao.optimisticlock.after.PessimisticOfflineLock;
import aplicacao.optimisticlock.after.PessimisticOfflineLock.LockLostException;
import aplicacao.optimisticlock.before.CheckThenUpdateService;
import aplicacao.optimisticlock.before.NaiveProductService;
import aplicacao.optimisticlock.modern.Catalog;
import aplicacao.optimisticlock.modern.Product;
import aplicacao.optimisticlock.modern.ProductEndpoint;
import aplicacao.optimisticlock.modern.SaveResult;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Demo do Optimistic Offline Lock no back-office de catálogo: Ana cuida de preços, Bruno cuida de
 * conteúdo, e os dois abrem a mesma cafeteira (CAF-06, v7) em telas separadas. Cada tela é uma
 * transação de negócio de minutos; nenhuma transação de banco fica aberta entre um request e outro.
 * Acompanhe a saída junto com docs/nivel-2/06-optimistic-offline-lock.html.
 */
public class OptimisticLockDemo {

    static final String SKU = Sample.SKU;
    static final long PROMO = 16_990;
    static final String NEW_DESC = "Alumínio, para fogão a gás e elétrico";
    static final String OLD_DESC = Sample.database().peek(SKU).description();
    static final long FULL_PRICE = Sample.database().peek(SKU).priceCents();

    public static void main(String[] args) {
        Locale.setDefault(Locale.forLanguageTag("pt-BR"));
        scenario1_lostUpdate();
        scenario2_versionInWhere();
        scenario3_resolvingConflicts();
        scenario4_modern();
    }

    static void sql(Database db) {
        for (String line : db.drainLog()) {
            say("   SQL  %s", line);
        }
    }

    /** Versão, preço e descrição gravados no banco agora. */
    static void expectRow(Database db, long version, long price, String description, String message) {
        Row now = db.peek(SKU);
        Checks.equal(List.of(version, price, description), List.of(now.version(), now.priceCents(), now.description()), message);
    }

    static void row(Database db, String label) {
        say("%s %s", label, Database.show(db.peek(SKU)));
    }

    static void scenario1_lostUpdate() {
        title("Cenário 1 — Antes: o salvar grava o objeto inteiro, e quem salva por último apaga o outro");
        Database db = Sample.database();
        NaiveProductService service = new NaiveProductService(db);

        section("Sem versão no WHERE");
        Row ana = service.open(SKU);
        say("09:00 Ana abre a tela:   %s", Database.show(ana));
        Row bruno = service.open(SKU);
        say("09:01 Bruno abre a tela: %s", Database.show(bruno));
        sql(db);
        service.save(ana.withPrice(PROMO));
        say("09:04 Ana muda o preço para %s e salva", brl(PROMO));
        sql(db);
        service.save(bruno.withDescription(NEW_DESC));
        say("09:09 Bruno corrige a descrição e salva (a tela dele ainda tem %s)", brl(bruno.priceCents()));
        sql(db);
        row(db, "banco:");
        expectRow(db, 9, FULL_PRICE, NEW_DESC, "antes: sem versão no WHERE, o preço da Ana some (lost update)");
        say("💥 lost update: o preço da promoção sumiu. Os dois UPDATEs deram certo e ninguém viu erro;");
        say("   Ana só vai descobrir quando a promoção sair no site pelo preço cheio.");

        section("Check-then-update: confere a versão no código e depois grava");
        db = Sample.database();
        CheckThenUpdateService checking = new CheckThenUpdateService(db);
        Row a = checking.open(SKU);
        Row b = checking.open(SKU);
        db.drainLog();
        say("Ana e Bruno abriram v7. Sem corrida, a conferência funciona:");
        String anaCalm = checking.save(a.withPrice(PROMO));
        say("09:04 Ana salva: %s", anaCalm);
        String brunoCalm = checking.save(b.withDescription(NEW_DESC));
        say("09:09 Bruno salva: %s", brunoCalm);
        Checks.that(anaCalm.equals("salvo") && brunoCalm.startsWith("recusado"), "antes: sem corrida, o check-then-update recusa o Bruno");
        expectRow(db, 8, PROMO, OLD_DESC, "antes: sem corrida, o preço da Ana fica");
        db.drainLog();

        db = Sample.database();
        CheckThenUpdateService racing = new CheckThenUpdateService(db);
        Row a2 = racing.open(SKU);
        Row b2 = racing.open(SKU);
        db.drainLog();
        String[] anaResult = new String[1];
        db.beforeNextWrite(() -> anaResult[0] = racing.save(a2.withPrice(PROMO)));
        String brunoResult = racing.save(b2.withDescription(NEW_DESC));
        say("Agora os dois clicam em salvar no mesmo segundo, e o salvar da Ana cai entre o SELECT e o UPDATE do Bruno:");
        sql(db);
        say("Ana: %s · Bruno: %s", anaResult[0], brunoResult);
        row(db, "banco:");
        Checks.equal(List.of("salvo", "salvo"), List.of(anaResult[0], brunoResult), "antes: na corrida, as duas conferências passam");
        expectRow(db, 9, FULL_PRICE, NEW_DESC, "antes: na corrida, o check-then-update perde o preço da Ana");
        say("💥 as duas conferências passaram e o preço sumiu de novo. Conferir e gravar em dois comandos");
        say("   deixa uma janela; a conferência precisa estar dentro do próprio UPDATE.");
    }

    static void scenario2_versionInWhere() {
        title("Cenário 2 — Depois: a versão vai no WHERE do UPDATE");
        Database db = Sample.database();
        EditProductService service = new EditProductService(db);

        Row ana = service.open(SKU);
        Row bruno = service.open(SKU);
        say("09:00 e 09:01: Ana e Bruno abrem v7; a tela guarda a versão num campo oculto.");
        db.drainLog();
        service.save("Ana", ana, ana.withPrice(PROMO), OnConflict.REJECT);
        say("09:04 Ana salva o preço:");
        sql(db);
        boolean conflict = false;
        try {
            service.save("Bruno", bruno, bruno.withDescription(NEW_DESC), OnConflict.REJECT);
        } catch (OptimisticLockException e) {
            conflict = true;
            say("09:09 Bruno salva a descrição:");
            sql(db);
            say("✓ 0 linhas: %s", e.getMessage());
            say("   a tela do Bruno mostra \"este produto mudou desde que você abriu; recarregue\"");
        }
        Row reloaded = service.open(SKU);
        service.save("Bruno", reloaded, reloaded.withDescription(NEW_DESC), OnConflict.REJECT);
        say("09:10 Bruno recarrega (v8, já com o preço da Ana), refaz a descrição e salva:");
        sql(db);
        row(db, "banco:");
        Checks.that(conflict, "depois: o save do Bruno sobre v7 conflita");
        expectRow(db, 9, PROMO, NEW_DESC, "depois: as duas edições ficam no banco (v9)");
        say("✓ as duas edições estão lá. O custo: Bruno refez o trabalho dele.");

        section("A mesma corrida do cenário 1, agora com a versão no WHERE");
        db = Sample.database();
        EditProductService racing = new EditProductService(db);
        Row a = racing.open(SKU);
        Row b = racing.open(SKU);
        db.drainLog();
        db.beforeNextWrite(() -> racing.save("Ana", a, a.withPrice(PROMO), OnConflict.REJECT));
        String brunoResult;
        try {
            racing.save("Bruno", b, b.withDescription(NEW_DESC), OnConflict.REJECT);
            brunoResult = "salvo";
        } catch (OptimisticLockException e) {
            brunoResult = "conflito (" + e.getMessage() + ")";
        }
        sql(db);
        say("Bruno: %s", brunoResult);
        row(db, "banco:");
        Checks.that(brunoResult.startsWith("conflito"), "depois: na mesma corrida, o Bruno recebe conflito");
        expectRow(db, 8, PROMO, OLD_DESC, "depois: na corrida, o preço da Ana fica e nada é apagado em silêncio");
        say("✓ o banco confere e grava na mesma instrução. Não sobra janela: um dos dois sempre ganha e o outro sabe.");
    }

    static void scenario3_resolvingConflicts() {
        title("Cenário 3 — O que fazer com o conflito: merge, last-writer-wins explícito ou lock pessimista");

        section("Merge de três vias, campos diferentes");
        Database db = Sample.database();
        EditProductService service = new EditProductService(db);
        Row ana = service.open(SKU);
        Row bruno = service.open(SKU);
        service.save("Ana", ana, ana.withPrice(PROMO), OnConflict.MERGE);
        db.drainLog();
        service.save("Bruno", bruno, bruno.withDescription(NEW_DESC), OnConflict.MERGE);
        say("Ana gravou o preço (v8). Bruno salva a descrição partindo de v7, com a política MERGE:");
        sql(db);
        say("base v7 × minha edição × banco v8: só eu mexi na descrição, só a Ana mexeu no preço");
        row(db, "banco:");
        expectRow(db, 9, PROMO, NEW_DESC, "merge: campos diferentes se juntam em v9");
        say("✓ nenhuma pergunta para o Bruno; o UPDATE do merge também leva a versão, então ele pode conflitar de novo.");

        section("Merge de três vias, o mesmo campo");
        db = Sample.database();
        service = new EditProductService(db);
        Row ana2 = service.open(SKU);
        Row bruno2 = service.open(SKU);
        service.save("Ana", ana2, ana2.withPrice(PROMO), OnConflict.MERGE);
        Row brunoPrice = bruno2.withPrice(17_990);
        boolean mergeConflict = false;
        try {
            service.save("Bruno", bruno2, brunoPrice, OnConflict.MERGE);
        } catch (MergeConflictException e) {
            mergeConflict = true;
            Checks.equal(List.of(List.of("preço"), PROMO, 8L), List.of(e.fields(), e.current().priceCents(), e.current().version()),
                    "merge: o mesmo campo conflita no preço, e o banco segue com o da Ana em v8");
            say("Bruno também mexeu no preço (%s) partindo de v7:", brl(brunoPrice.priceCents()));
            say("✓ %s: Ana gravou %s em v%d; a tela mostra os dois valores e o Bruno escolhe",
                    e.getMessage(), brl(e.current().priceCents()), e.current().version());
        }
        db.drainLog();
        Checks.that(mergeConflict, "merge: os dois mexeram no preço, o merge não decide sozinho");
        expectRow(db, 8, PROMO, OLD_DESC, "merge: o conflito não grava nada");

        section("Last-writer-wins, como escolha explícita");
        Row forced = service.save("Bruno", bruno2, brunoPrice, OnConflict.OVERWRITE);
        say("Bruno clica em \"sobrescrever mesmo assim\":");
        sql(db);
        say("banco: %s", Database.show(forced));
        say("auditoria: %s", service.audit().get(0));
        expectRow(db, 9, 17_990, OLD_DESC, "overwrite: o preço do Bruno vence, por escolha");
        Checks.that(forced.equals(db.peek(SKU)) && service.audit().size() == 1, "overwrite: devolve o que gravou e deixa 1 registro de auditoria");
        say("O preço da Ana se perdeu, mas por decisão de alguém que viu o conflito, e ficou registrado.");

        section("Para comparar: Pessimistic Offline Lock (lock com dono e expiração de 30 min)");
        db = Sample.database();
        Clock clock = new Clock(9, 0);
        PessimisticOfflineLock locks = new PessimisticOfflineLock(db, clock);
        Row anaLocked = locks.openForEdit(SKU, "Ana");
        say("09:00 Ana abre para edição:");
        sql(db);
        clock.set(9, 1);
        Row brunoTry = locks.openForEdit(SKU, "Bruno");
        Checks.that(brunoTry == null, "lock pessimista: Bruno não abre enquanto a Ana segura o lock");
        say("09:01 Bruno tenta abrir: %s", brunoTry == null ? "tela só leitura, \"Ana está editando\"" : "abriu");
        sql(db);
        say("09:05 Ana sai para um café sem salvar. Bruno espera.");
        clock.set(9, 31);
        Row brunoLocked = locks.openForEdit(SKU, "Bruno");
        say("09:31 o lock da Ana expira e Bruno finalmente abre:");
        sql(db);
        clock.set(9, 50);
        say("09:50 Ana volta e salva o preço:");
        boolean lost = false;
        try {
            locks.save("Ana", anaLocked.withPrice(PROMO));
        } catch (LockLostException e) {
            say("✓ recusado: %s", e.getMessage());
            lost = true;
        }
        Checks.that(brunoLocked != null && lost, "lock pessimista: o lock expirado passa ao Bruno e o save da Ana é recusado");
        clock.set(9, 55);
        locks.save("Bruno", brunoLocked.withDescription(NEW_DESC));
        say("09:55 Bruno salva a descrição:");
        sql(db);
        row(db, "banco:");
        expectRow(db, 8, FULL_PRICE, NEW_DESC, "lock pessimista: só a descrição do Bruno entra (v8)");
        say("Nenhuma edição foi apagada, mas Bruno ficou 30 minutos parado por causa de um lock abandonado,");
        say("e Ana perdeu a edição do mesmo jeito. Vale quando conflitar é caro e raro editar ao mesmo tempo.");
    }

    static void scenario4_modern() {
        title("Cenário 4 — Moderno: record com versão, SaveResult selado, ETag/If-Match e retry só no automático");
        Database db = Sample.database();
        Catalog catalog = new Catalog(db);

        section("Conflito como valor: Saved | Conflict");
        Product ana = catalog.find(SKU);
        Product bruno = catalog.find(SKU);
        List<String> outcomes = new ArrayList<>();
        for (Product edit : new Product[] {ana.withPrice(PROMO), bruno.withDescription(NEW_DESC)}) {
            String who = edit.priceCents() == PROMO ? "Ana" : "Bruno";
            String msg = switch (catalog.save(edit)) {
                case SaveResult.Saved(Product saved) -> "Saved, agora em v" + saved.version();
                case SaveResult.Conflict(Product current, Product yours) ->
                        "Conflict: sua edição partiu de v" + yours.version() + ", o atual é v" + current.version()
                                + " (" + brl(current.priceCents()) + ")";
            };
            say("%-5s → %s", who, msg);
            outcomes.add(msg);
        }
        Checks.that(outcomes.get(0).startsWith("Saved") && outcomes.get(1).startsWith("Conflict"), "moderno = depois: Ana salva, Bruno recebe Conflict");
        expectRow(db, 8, PROMO, OLD_DESC, "moderno = depois na corrida: o preço da Ana fica em v8");
        say("O switch sobre o tipo selado não compila se alguém esquecer o caso do conflito.");

        section("O mesmo contrato em HTTP");
        db = Sample.database();
        ProductEndpoint api = new ProductEndpoint(new Catalog(db));
        ProductEndpoint.Response got = api.get(SKU);
        say("%-40s → %d  ETag: %s", "GET  /products/" + SKU, got.status(), got.etag());
        Product body = Product.of(db.peek(SKU));
        ProductEndpoint.Response noMatch = api.put(SKU, null, body.withPrice(PROMO));
        print(noMatch, "PUT  sem If-Match (Ana, preço)");
        ProductEndpoint.Response anaPut = api.put(SKU, got.etag(), body.withPrice(PROMO));
        print(anaPut, "PUT  If-Match: " + got.etag() + " (Ana, preço)");
        ProductEndpoint.Response brunoPut = api.put(SKU, got.etag(), body.withDescription(NEW_DESC));
        print(brunoPut, "PUT  If-Match: " + got.etag() + " (Bruno, descrição)");
        Checks.equal(List.of(200, 428, 200, 412), List.of(got.status(), noMatch.status(), anaPut.status(), brunoPut.status()),
                "HTTP: GET 200, sem If-Match 428, Ana 200, Bruno 412");
        Checks.equal(List.of("\"v7\"", "\"v8\"", "\"v8\""), List.of(got.etag(), anaPut.etag(), brunoPut.etag()), "HTTP: ETag v7 → v8");
        expectRow(db, 8, PROMO, OLD_DESC, "HTTP: o 412 não grava nada por cima do preço da Ana");
        db.drainLog();

        section("Retry automático, para o que dá para recalcular");
        db = Sample.database();
        Catalog cat = new Catalog(db);
        Product anaEdit = cat.find(SKU).withPrice(PROMO);
        db.drainLog();
        db.beforeNextWrite(() -> cat.save(anaEdit));
        Catalog.Adjusted adj = cat.update(SKU, p -> p.withStock(p.stock() - 3), 3);
        say("O job do ERP baixa 3 unidades (venda na loja física) enquanto Ana grava o preço:");
        sql(db);
        say("✓ %d tentativas; banco: %s", adj.attempts(), Database.show(adj.product().toRow()));
        Checks.equal(2, adj.attempts(), "retry: a baixa conflita uma vez e passa na 2ª tentativa");
        Checks.equal(List.of(9L, PROMO, 37), List.of(db.peek(SKU).version(), db.peek(SKU).priceCents(), db.peek(SKU).stock()),
                "retry: o preço da Ana e a baixa de 3 unidades ficam os dois");
        Checks.equal(db.peek(SKU), adj.product().toRow(), "retry: o produto devolvido é o que está no banco");
        say("\"estoque menos 3\" é recalculado sobre a versão nova, então repetir é seguro.");
        say("Repetir o salvar do Bruno não é: ele decidiu olhando a v7, e o retry gravaria a tela dele");
        say("por cima de um preço que ele nunca viu. Para edição humana, devolva o Conflict para a tela.");
    }

    static void print(ProductEndpoint.Response r, String label) {
        say("%-40s → %d%s  %s", label, r.status(), r.etag() == null ? "" : "  ETag: " + r.etag(), r.body());
    }
}
