package aplicacao.modular;

import aplicacao.modular.after.catalogo.CatalogoModulo;
import aplicacao.modular.after.catalogo.api.CatalogoApi;
import aplicacao.modular.after.catalogo.api.CursoResumo;
import aplicacao.modular.after.certificados.CertificadosModulo;
import aplicacao.modular.after.compartilhado.Barramento;
import aplicacao.modular.after.matricula.MatriculaModulo;
import aplicacao.modular.after.matricula.api.MatriculaApi;
import aplicacao.modular.after.notificacoes.NotificacoesModulo;
import aplicacao.modular.after.relatorios.RelatorioApressado;
import aplicacao.modular.before.catalogo.Curso;
import aplicacao.modular.before.catalogo.CursoRepo;
import aplicacao.modular.before.certificados.CertificadoGerador;
import aplicacao.modular.before.matricula.MatriculaServico;
import aplicacao.modular.before.notificacoes.NotificacaoSender;
import aplicacao.common.Checks;
import aplicacao.common.Console;

import java.util.List;
import java.util.Optional;

/**
 * Monolito modular: módulos com fronteira imposta no código, ainda no mesmo processo.
 * Cenário: plataforma de cursos com catálogo, matrícula, certificados e notificações.
 */
public final class ModularMonolithDemo {

    private static final String ANTES = "aplicacao.modular.before.";
    private static final String DEPOIS = "aplicacao.modular.after.";

    public static void main(String[] args) {
        cenario1BolaDeLama();
        cenario2Modulos();
        cenario3VerificadorPegaAtalho();
        cenario4ExtrairModulo();
    }

    private static void cenario1BolaDeLama() {
        Console.title("1. Antes: todo módulo chama as entranhas dos outros, e há ciclo");
        CursoRepo cursos = new CursoRepo();
        cursos.salvar(new Curso("java", "Java 21 na prática", 40));
        NotificacaoSender notificacoes = new NotificacaoSender();
        CertificadoGerador certificados = new CertificadoGerador(notificacoes);
        MatriculaServico matriculas = new MatriculaServico(cursos, certificados);
        certificados.ligar(matriculas);
        notificacoes.ligar(matriculas);
        matriculas.concluir("Ana", "java");
        Console.say("funciona: %s | %s", certificados.emitidos, notificacoes.enviadas);

        var v = new VerificadorDeModulos(ANTES).examinar(MatriculaServico.class, CertificadoGerador.class, NotificacaoSender.class, CursoRepo.class);
        Console.say("dependências entre módulos: %s", v.dependencias());
        Console.say("ciclo: %s", v.ciclo());
        v.violacoes().forEach(x -> Console.say("fronteira violada: %s", x));
    }

    private static void cenario2Modulos() {
        Console.title("2. Depois: módulos falam por API e por fatos; nenhum conhece a implementação do outro");
        Barramento barramento = new Barramento();
        CatalogoApi catalogo = CatalogoModulo.criar();
        MatriculaApi matricula = MatriculaModulo.criar(catalogo, barramento);
        CertificadosModulo certificados = CertificadosModulo.criar(barramento);
        NotificacoesModulo notificacoes = NotificacoesModulo.criar(barramento);

        matricula.matricular("Ana", "java");
        matricula.concluir("Ana", "java");
        Console.say("certificados: %s", certificados.emitidos());
        Console.say("notificações: %s", notificacoes.enviadas());
        try {
            matricula.concluir("Bruno", "java");
        } catch (IllegalStateException e) {
            Console.say("regra do módulo Matrícula: %s", e.getMessage());
        }
    }

    private static void cenario3VerificadorPegaAtalho() {
        Console.title("3. O verificador de fronteiras: o que o compilador não impede, o teste impede");
        var limpo = new VerificadorDeModulos(DEPOIS).examinar(
                aplicacao.modular.after.certificados.CertificadosModulo.class,
                aplicacao.modular.after.notificacoes.NotificacoesModulo.class,
                MatriculaModulo.class);
        Console.say("módulos sem atalhos: violações = %s, ciclo = %s", limpo.violacoes(), limpo.ciclo());
        var comAtalho = new VerificadorDeModulos(DEPOIS).examinar(RelatorioApressado.class, MatriculaModulo.class);
        Console.say("módulo que usa MatriculaModulo em vez de MatriculaApi: %s", comAtalho.violacoes());
        Console.say("(o verificador lê o bytecode, então enxerga até o que só aparece dentro de um método.)");
        // a demo examina só as classes de montagem; as implementações package-private (MatriculaImpl, CatalogoImpl)
        // e o catálogo também têm de respeitar a fronteira
        var todos = new VerificadorDeModulos(DEPOIS).examinar(
                CatalogoModulo.class, classe(DEPOIS + "catalogo.CatalogoImpl"),
                MatriculaModulo.class, classe(DEPOIS + "matricula.MatriculaImpl"),
                aplicacao.modular.after.certificados.CertificadosModulo.class,
                aplicacao.modular.after.notificacoes.NotificacoesModulo.class);
        Checks.equal(List.of(), todos.violacoes(), "nenhuma classe dos módulos (implementações incluídas) pode usar tipo de fora de api");
        Checks.equal(null, todos.ciclo(), "o grafo dos módulos, implementações incluídas, não pode ter ciclo");
    }

    private static void cenario4ExtrairModulo() {
        Console.title("4. Extrair um módulo vira trocar uma implementação da API");
        // Um catálogo "remoto": implementa a mesma CatalogoApi, mas por trás vai buscar em outro serviço.
        CatalogoApi remoto = id -> id.equals("java")
                ? Optional.of(new CursoResumo("java", "Java 21 na prática (via HTTP)", 40)) : Optional.empty();
        Barramento barramento = new Barramento();
        MatriculaApi matricula = MatriculaModulo.criar(remoto, barramento);
        CertificadosModulo certificados = CertificadosModulo.criar(barramento);
        matricula.matricular("Carla", "java");
        matricula.concluir("Carla", "java");
        Console.say("a Matrícula não mudou uma linha; certificado: %s", certificados.emitidos());
    }

    private static Class<?> classe(String nome) {
        try {
            return Class.forName(nome);
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException("classe não encontrada: " + nome, e);
        }
    }

    private ModularMonolithDemo() {
    }
}
