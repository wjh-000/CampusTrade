package cn.campustrade.config;

import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** 兼容第四阶段的 H2 与 MySQL 数据文件。先补新唯一键，再移除旧键，允许中断后重启。 */
@Component
@DependsOnDatabaseInitialization
public class TradeUpgrade implements SmartInitializingSingleton {
    private final JdbcTemplate db;

    public TradeUpgrade(JdbcTemplate db) { this.db = db; }

    @Override
    public void afterSingletonsInstantiated() {
        if (missing("notice", "item_id")) db.execute("ALTER TABLE notice ADD COLUMN item_id BIGINT");
        if (missing("chat_room", "context_order"))
            db.execute("ALTER TABLE chat_room ADD COLUMN context_order BIGINT DEFAULT 0 NOT NULL");
        boolean mysql = db.getDataSource() != null && Boolean.TRUE.equals(
                db.execute((org.springframework.jdbc.core.ConnectionCallback<Boolean>) connection ->
                        connection.getMetaData().getDatabaseProductName().equals("MySQL")));
        String query = """
                SELECT c.constraint_name FROM information_schema.table_constraints c
                JOIN information_schema.key_column_usage k ON k.constraint_name=c.constraint_name
                    AND k.table_schema=c.table_schema AND k.table_name=c.table_name
                WHERE LOWER(c.table_name)='chat_room' AND c.constraint_type='UNIQUE'
                    AND c.table_schema=%s
                GROUP BY c.constraint_name HAVING COUNT(*)=?
                """.formatted(mysql ? "DATABASE()" : "CURRENT_SCHEMA()");
        if (db.queryForList(query, String.class, 3).isEmpty())
            db.execute("ALTER TABLE chat_room ADD CONSTRAINT uk_room_context UNIQUE(item_id,buyer_id,context_order)");
        for (var name : db.queryForList(query, String.class, 2)) {
            if (!name.matches("[a-zA-Z0-9_]+")) throw new IllegalStateException("请核对旧会话唯一键名称");
            // H2 自动生成的名称可能包含大写，必须引用元数据返回的原始拼写。
            String drop = mysql ? "INDEX `" + name + "`" : "CONSTRAINT \"" + name + "\"";
            db.execute("ALTER TABLE chat_room DROP " + drop);
        }
        db.update("""
                INSERT INTO handover(order_id,deadline)
                SELECT o.id, GREATEST(o.updated_at+172800000,COALESCE(m.meet_at+86400000,0))
                FROM trade_order o LEFT JOIN meeting m ON m.order_id=o.id AND m.confirmed=TRUE
                LEFT JOIN handover h ON h.order_id=o.id WHERE o.status='ACCEPTED' AND h.order_id IS NULL
                """);
    }

    private boolean missing(String table, String column) {
        return db.query("SELECT * FROM " + table + " WHERE 1=0", rs -> {
            var data = rs.getMetaData();
            for (int i=1; i<=data.getColumnCount(); i++)
                if (column.equalsIgnoreCase(data.getColumnName(i))) return false;
            return true;
        });
    }
}
