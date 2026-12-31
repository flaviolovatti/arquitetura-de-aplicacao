package aplicacao.modular.before.certificados;

import aplicacao.modular.before.matricula.MatriculaServico;
import aplicacao.modular.before.notificacoes.NotificacaoSender;

import java.util.ArrayList;
import java.util.List;

public class CertificadoGerador {

    private MatriculaServico matriculas;                 // depende de volta de quem o chama: ciclo
    private final NotificacaoSender notificacoes;
    public final List<String> emitidos = new ArrayList<>();

    public CertificadoGerador(NotificacaoSender notificacoes) {
        this.notificacoes = notificacoes;
    }

    public void ligar(MatriculaServico matriculas) {
        this.matriculas = matriculas;
    }

    public void emitir(String aluno, String curso, int horas) {
        if (matriculas.concluidos.stream().noneMatch(c -> c.startsWith(aluno + ":"))) return;   // o ciclo: pergunta de volta
        emitidos.add("certificado de " + aluno + " em " + curso + " (" + horas + "h)");
        notificacoes.enviar(aluno, "seu certificado de " + curso + " está pronto");
    }
}
