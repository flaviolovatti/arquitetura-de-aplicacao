package aplicacao;

import aplicacao.clean.CleanArchitectureDemo;
import aplicacao.datamapper.DataMapperDemo;
import aplicacao.dto.DtoDemo;
import aplicacao.identitymap.IdentityMapDemo;
import aplicacao.modular.ModularMonolithDemo;
import aplicacao.optimisticlock.OptimisticLockDemo;
import aplicacao.ports.PortsAndAdaptersDemo;
import aplicacao.servicelayer.ServiceLayerDemo;
import aplicacao.slices.FatiasDemo;
import aplicacao.unitofwork.UnitOfWorkDemo;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * Ponto de entrada único para todos os exemplos, na ordem de estudo.
 *
 * <pre>
 *   Launcher                lista os exemplos
 *   Launcher 3              roda o exemplo pelo número
 *   Launcher service-layer  roda o exemplo pelo id
 * </pre>
 *
 * Os exemplos estão em quatro níveis, e cada nível usa o que o anterior construiu:
 * 1 fronteiras da aplicação, 2 persistência sem vazar, 3 dependências para dentro, 4 organizar a aplicação inteira.
 * As versões ficam em subpacotes {@code before} (o código sem a técnica), {@code after} (a técnica) e,
 * quando há, {@code modern} (o mesmo problema com Java atual). Cada demo tem o seu próprio {@code main}
 * e pode ser rodada direto pela IDE.
 * Para adicionar um exemplo novo: crie o pacote com a classe {@code XxxDemo} e registre uma linha em {@link #EXAMPLES}.
 */
public final class Launcher {

    @FunctionalInterface
    interface Demo {
        void run(String[] args) throws Exception;
    }

    record Example(String number, String id, String title, String doc, Demo demo) {
    }

    static final List<Example> EXAMPLES = List.of(
            // Nível 1 · Fronteiras da aplicação
            new Example("01", "service-layer", "Service Layer", "nivel-1/01-service-layer.html", ServiceLayerDemo::main),
            new Example("02", "dto", "DTO", "nivel-1/02-dto.html", DtoDemo::main),
            // Nível 2 · Persistência sem vazar
            new Example("03", "data-mapper", "Data Mapper", "nivel-2/03-data-mapper.html", DataMapperDemo::main),
            new Example("04", "identity-map", "Identity Map", "nivel-2/04-identity-map.html", IdentityMapDemo::main),
            new Example("05", "unit-of-work", "Unit of Work", "nivel-2/05-unit-of-work.html", UnitOfWorkDemo::main),
            new Example("06", "optimistic-lock", "Optimistic Offline Lock", "nivel-2/06-optimistic-offline-lock.html", OptimisticLockDemo::main),
            // Nível 3 · Dependências para dentro
            new Example("07", "ports", "Ports & Adapters", "nivel-3/07-ports-and-adapters.html", PortsAndAdaptersDemo::main),
            new Example("08", "clean-architecture", "Clean Architecture", "nivel-3/08-clean-architecture.html", CleanArchitectureDemo::main),
            // Nível 4 · Organizar a aplicação inteira
            new Example("09", "vertical-slices", "Vertical Slice Architecture", "nivel-4/09-vertical-slices.html", FatiasDemo::main),
            new Example("10", "modular-monolith", "Monolito modular", "nivel-4/10-modular-monolith.html", ModularMonolithDemo::main)
    );

    private Launcher() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length == 0) {
            printList();
            return;
        }
        Optional<Example> found = find(args[0]);
        if (found.isEmpty()) {
            System.out.println("Exemplo não encontrado: " + args[0]);
            printList();
            System.exit(1);
        }
        Example e = found.get();
        System.out.printf("▶ %s %s  (página: docs/%s)%n", e.number(), e.title(), e.doc());
        e.demo().run(Arrays.copyOfRange(args, 1, args.length));
    }

    static Optional<Example> find(String key) {
        String k = key.toLowerCase();
        return EXAMPLES.stream()
                .filter(e -> e.number().equals(k) || e.id().equals(k) || String.valueOf(Integer.parseInt(e.number())).equals(k))
                .findFirst();
    }

    private static void printList() {
        System.out.println("Uso: Launcher <número|id>\n");
        for (Example e : EXAMPLES) {
            System.out.printf("  %s  %-20s %s%n", e.number(), e.id(), e.title());
        }
    }
}
