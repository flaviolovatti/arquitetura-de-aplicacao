package aplicacao.ports.after.adapters;

import aplicacao.ports.Database;
import aplicacao.ports.after.core.Inventory;

/** Adaptador de saída: a porta Inventory em cima da tabela de produtos. */
public final class SqlInventory implements Inventory {

    private final Database db;

    public SqlInventory(Database db) {
        this.db = db;
    }

    @Override
    public int available(String sku) {
        return db.selectStock(sku);
    }

    @Override
    public long unitPriceCents(String sku) {
        return db.selectPrice(sku);
    }

    @Override
    public void reserve(String sku, int quantity) {
        db.updateStock(sku, -quantity);
    }
}
