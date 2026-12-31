package aplicacao.ports.after;

import aplicacao.ports.Database;
import aplicacao.ports.MailServer;
import aplicacao.ports.PagaFacilSdk;
import aplicacao.ports.PixNowApi;
import aplicacao.ports.after.adapters.PagaFacilPaymentAdapter;
import aplicacao.ports.after.adapters.PixNowPaymentAdapter;
import aplicacao.ports.after.adapters.SmtpNotifier;
import aplicacao.ports.after.adapters.SqlInventory;
import aplicacao.ports.after.adapters.SqlOrderStore;
import aplicacao.ports.after.core.CheckoutUseCase;
import aplicacao.ports.after.core.PaymentGateway;
import aplicacao.ports.after.core.PlaceOrder;

/**
 * A raiz de composição: o único lugar que conhece núcleo e adaptadores ao mesmo tempo.
 * É aqui (e só aqui) que a configuração escolhe o gateway.
 */
public final class Wiring {

    private Wiring() {
    }

    public static CheckoutUseCase production(Database db, PaymentGateway gateway, MailServer mail) {
        return new PlaceOrder(new SqlInventory(db), gateway, new SqlOrderStore(db), new SmtpNotifier(mail));
    }

    public static PaymentGateway gateway(String name, PagaFacilSdk pagaFacil, PixNowApi pixNow) {
        return switch (name) {
            case "pagafacil" -> new PagaFacilPaymentAdapter(pagaFacil);
            case "pixnow" -> new PixNowPaymentAdapter(pixNow);
            default -> throw new IllegalArgumentException("gateway desconhecido: " + name);
        };
    }
}
