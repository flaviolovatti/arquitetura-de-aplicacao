package aplicacao.modular.after.certificados;

import aplicacao.modular.after.compartilhado.Barramento;
import aplicacao.modular.after.matricula.api.CursoConcluido;

import java.util.ArrayList;
import java.util.List;

/** Reage a CursoConcluido. Não conhece o módulo Matrícula, só o fato que ele publica. */
public final class CertificadosModulo {

    private final List<String> emitidos = new ArrayList<>();

    public static CertificadosModulo criar(Barramento barramento) {
        CertificadosModulo m = new CertificadosModulo();
        barramento.assinar(CursoConcluido.class,
                c -> m.emitidos.add("certificado de " + c.aluno() + " em " + c.nomeDoCurso() + " (" + c.horas() + "h)"));
        return m;
    }

    public List<String> emitidos() {
        return List.copyOf(emitidos);
    }
}
