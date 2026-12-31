package aplicacao.ports.after.adapters;

import static aplicacao.common.Console.brl;

import aplicacao.ports.after.core.CheckoutUseCase;
import aplicacao.ports.after.core.OrderResult;
import aplicacao.ports.after.core.PlaceOrderCommand;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Outro adaptador de entrada: o CSV B2B. Formato diferente, o mesmo caso de uso do site. */
public final class CsvImportAdapter {

    private final CheckoutUseCase checkout;

    public CsvImportAdapter(CheckoutUseCase checkout) {
        this.checkout = checkout;
    }

    public List<String> run(List<String> csv) {
        List<String> report = new ArrayList<>();
        for (String line : csv) {
            String[] f = line.split(";");
            String[] item = f[2].split(":");
            OrderResult r = checkout.place(
                    new PlaceOrderCommand(f[0], f[1], Map.of(item[0], Integer.parseInt(item[1])), f[3]));
            report.add(f[0] + " · " + switch (r.status()) {
                case PLACED -> r.orderId() + " · " + brl(r.totalCents());
                case OUT_OF_STOCK -> "sem estoque";
                case DECLINED -> "recusado";
                case PAYMENT_UNAVAILABLE -> "gateway fora, fica para a próxima rodada";
            });
        }
        return report;
    }
}
