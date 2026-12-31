package aplicacao.slices.after;

import aplicacao.slices.Aplicacao;
import aplicacao.slices.Resposta;
import aplicacao.slices.after.agenda.AgendaDoDia;
import aplicacao.slices.after.cancelar.Cancelar;
import aplicacao.slices.after.ocupacao.OcupacaoDoMes;
import aplicacao.slices.after.remarcar.Remarcar;
import aplicacao.slices.after.reservar.Reservar;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.List;

/** As rotas: cada uma entrega o pedido à sua fatia, e mais nada. */
public final class Rotas implements Aplicacao {

    private final Reservar reservar;
    private final Remarcar remarcar;
    private final Cancelar cancelar;
    private final AgendaDoDia agenda;
    private final OcupacaoDoMes ocupacao;

    public Rotas(Reservar reservar, Remarcar remarcar, Cancelar cancelar, AgendaDoDia agenda, OcupacaoDoMes ocupacao) {
        this.reservar = reservar;
        this.remarcar = remarcar;
        this.cancelar = cancelar;
        this.agenda = agenda;
        this.ocupacao = ocupacao;
    }

    @Override
    public Resposta reservar(String sala, String pessoa, LocalDateTime inicio, int minutos) {
        return reservar.executar(sala, pessoa, inicio, minutos);
    }

    @Override
    public Resposta remarcar(long id, LocalDateTime novoInicio) {
        return remarcar.executar(id, novoInicio);
    }

    @Override
    public Resposta cancelar(long id, LocalDateTime agora) {
        return cancelar.executar(id, agora);
    }

    @Override
    public List<String> agenda(String sala, LocalDate dia) {
        return agenda.executar(sala, dia);
    }

    @Override
    public double ocupacao(String sala, YearMonth mes) {
        return ocupacao.executar(sala, mes);
    }
}
