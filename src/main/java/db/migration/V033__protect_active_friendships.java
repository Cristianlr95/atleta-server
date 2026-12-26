package db.migration;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

import java.sql.Connection;
import java.sql.Statement;

/** Preserve attempt IDs; enforce one active relationship per unordered pair. */
public class V033__protect_active_friendships extends BaseJavaMigration {
    @Override
    public void migrate(Context context) throws Exception {
        Connection connection = context.getConnection();
        String engine = connection.getMetaData().getDatabaseProductName();
        if (!"PostgreSQL".equals(engine) && !"H2".equals(engine)) {
            throw new IllegalStateException("Unsupported friendship migration database: " + engine);
        }
        try (Statement statement = connection.createStatement()) {
            try (var duplicates = statement.executeQuery("""
                    SELECT LEAST(requester_user_id, target_user_id), GREATEST(requester_user_id, target_user_id)
                    FROM friendships WHERE status IN ('PENDIENTE', 'ACEPTADA')
                    GROUP BY LEAST(requester_user_id, target_user_id), GREATEST(requester_user_id, target_user_id)
                    HAVING COUNT(*) > 1
                    """)) {
                if (duplicates.next()) {
                    throw new IllegalStateException("Multiple active friendships exist; reconcile explicitly before migration V033");
                }
            }
            if ("PostgreSQL".equals(engine)) {
                statement.execute("""
                        CREATE UNIQUE INDEX uq_friendships_active_pair ON friendships
                        (LEAST(requester_user_id, target_user_id), GREATEST(requester_user_id, target_user_id))
                        WHERE status IN ('PENDIENTE', 'ACEPTADA')
                        """);
            } else {
                statement.execute("""
                        ALTER TABLE friendships ADD COLUMN active_pair_low UUID GENERATED ALWAYS AS
                        (CASE WHEN status IN ('PENDIENTE', 'ACEPTADA') THEN LEAST(requester_user_id, target_user_id) ELSE NULL END)
                        """);
                statement.execute("""
                        ALTER TABLE friendships ADD COLUMN active_pair_high UUID GENERATED ALWAYS AS
                        (CASE WHEN status IN ('PENDIENTE', 'ACEPTADA') THEN GREATEST(requester_user_id, target_user_id) ELSE NULL END)
                        """);
                statement.execute("CREATE UNIQUE INDEX uq_friendships_active_pair ON friendships (active_pair_low, active_pair_high)");
            }
            statement.execute("DROP INDEX uq_friendships_pair");
        }
    }
}
