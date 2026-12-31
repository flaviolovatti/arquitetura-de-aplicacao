package aplicacao.slices.after.cancelar;

import aplicacao.slices.Resposta;
import aplicacao.slices.after.Reservas;

import java.time.LocalDateTime;

/** A fatia de cancelar. */
public final class Cancelar {

    private final Reservas reservas;

    public Cancelar(Reservas reservas) {
        this.reservas = reservas;
    }

    public Resposta executar(long id, LocalDateTime agora) {
        reservas.gravar(reservas.ler(id).cancelar(agora));
        return Resposta.ok(id);
    }
}
