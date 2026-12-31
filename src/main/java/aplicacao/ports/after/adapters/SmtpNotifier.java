package aplicacao.ports.after.adapters;

import static aplicacao.common.Console.brl;

import aplicacao.ports.MailServer;
import aplicacao.ports.after.core.Notifier;

/** Adaptador de saída: a porta Notifier vira um e-mail de verdade. */
public final class SmtpNotifier implements Notifier {

    private final MailServer mail;

    public SmtpNotifier(MailServer mail) {
        this.mail = mail;
    }

    @Override
    public void orderConfirmed(String email, String orderId, long totalCents) {
        mail.send(email, "Pedido " + orderId + " confirmado: " + brl(totalCents));
    }
}
