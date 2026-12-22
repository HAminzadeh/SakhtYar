package com.sakhtyar.quality;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * Opt-in metadata-only observation of the existing product datasource.
 * No external address, identifiers, SQL, credentials, or mutation input accepted.
 * Neither this result nor a successful TCP probe establishes REAL/TEST isolation.
 */
@RestController
@ConditionalOnProperty(name = "app.ukg.database-observation.enabled", havingValue = "true")
public class KnowledgeDatabaseAdminController {
    private static final String QUERY = """
        SELECT (current_user = session_user AND r.rolcanlogin AND NOT r.rolsuper
                AND NOT r.rolbypassrls AND NOT r.rolcreaterole AND NOT r.rolcreatedb
                AND current_setting('row_security') = 'on') AS restricted,
               (SELECT count(*) FROM pg_catalog.pg_class c
                   JOIN pg_catalog.pg_namespace n ON n.oid=c.relnamespace
                   WHERE n.nspname='public' AND c.relkind IN ('r','p')) AS tables,
               (SELECT count(*) FROM pg_catalog.pg_class c
                   JOIN pg_catalog.pg_namespace n ON n.oid=c.relnamespace
                   WHERE n.nspname='public' AND c.relkind IN ('i','I')) AS indexes,
               (SELECT count(*) FROM pg_catalog.pg_class c
                   JOIN pg_catalog.pg_namespace n ON n.oid=c.relnamespace
                   WHERE n.nspname='public' AND c.relkind IN ('r','p')
                   AND pg_catalog.pg_has_role(current_user, c.relowner, 'MEMBER')) AS owned_tables,
               EXISTS(SELECT 1 FROM pg_catalog.pg_class c
                   JOIN pg_catalog.pg_namespace n ON n.oid=c.relnamespace
                   WHERE n.nspname='public' AND c.relname='flyway_schema_history') AS history_present,
               pg_catalog.has_schema_privilege(current_user, 'public', 'CREATE') AS schema_create
          FROM pg_catalog.pg_roles r WHERE r.rolname=current_user
        """;
    private final JdbcTemplate jdbc;

    public KnowledgeDatabaseAdminController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record Observation(String state, boolean runtimeRestricted, long tables,
                              long indexes, long ownedTables, boolean migrationHistoryPresent,
                              boolean schemaCreate, boolean isolationVerified,
                              boolean mutationsAuthorized) {}

    static boolean permitted(Authentication auth) {
        return auth != null && auth.isAuthenticated() && auth.getAuthorities() != null
                && auth.getAuthorities().stream().anyMatch(a -> "USER_MANAGE".equals(a.getAuthority()))
                && auth.getAuthorities().stream().noneMatch(a -> "ROLE_TESTER".equals(a.getAuthority()));
    }

    @GetMapping("/api/v1/admin/quality/ukg-database-observation")
    public Observation inspect(Authentication auth) {
        if (!permitted(auth)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Database observation denied");
        }
        try {
            Observation result = jdbc.query((PreparedStatementCreator) connection -> {
                PreparedStatement statement = connection.prepareStatement(QUERY);
                try {
                    statement.setQueryTimeout(3);
                    statement.setMaxRows(1);
                    return statement;
                } catch (java.sql.SQLException ex) {
                    statement.close();
                    throw ex;
                }
            }, (ResultSetExtractor<Observation>) cursor -> {
                if (!cursor.next()) throw new java.sql.SQLException("No identity evidence");
                long owned = cursor.getLong("owned_tables");
                boolean create = cursor.getBoolean("schema_create");
                return new Observation("OBSERVATION_ONLY",
                        cursor.getBoolean("restricted") && owned == 0 && !create,
                        cursor.getLong("tables"), cursor.getLong("indexes"), owned,
                        cursor.getBoolean("history_present"), create, false, false);
            });
            if (result == null) throw new IllegalStateException("No metadata");
            return result;
        } catch (RuntimeException ex) {
            // Do not leak driver messages, endpoint, user, raw SQL or connection details.
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Database observation unavailable");
        }
    }
}
