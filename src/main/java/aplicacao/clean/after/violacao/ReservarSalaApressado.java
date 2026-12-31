package aplicacao.clean.after.violacao;

import aplicacao.clean.after.adapters.MemoriaReservas;

/**
 * Exemplo do que a regra de dependência pega: um "caso de uso" que escolhe a infraestrutura por conta própria.
 * Funciona, compila e passa nos testes, e é exatamente por isso que precisa de uma verificação automática.
 */
public final class ReservarSalaApressado {

    private final MemoriaReservas reservas = new MemoriaReservas();

    public int quantasNaSala(String sala) {
        return reservas.daSala(sala).size();
    }
}
