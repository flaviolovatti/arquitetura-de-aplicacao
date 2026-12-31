package aplicacao.ports.after.adapters;

import aplicacao.ports.Database;
import aplicacao.ports.after.core.OrderStore;

import java.util.Map;

/** Adaptador de saída: a porta OrderStore em cima da tabela de pedidos. */
public final class SqlOrderStore implements OrderStore {

    private final Database db;

    public SqlOrderStore(Database db) {
        this.db = db;
    }

    @Override
    public String save(String customer, long totalCents, Map<String, Integer> items) {
        return db.insertOrder(customer, totalCents);
    }
}
