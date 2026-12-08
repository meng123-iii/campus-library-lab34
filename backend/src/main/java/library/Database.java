package library;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

final class Database {
    private final String url = requiredEnv("DB_URL");
    private final String user = requiredEnv("DB_USER");
    private final String password = requiredEnv("DB_PASSWORD");

    private static String requiredEnv(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("Missing environment variable " + name);
        }
        return value;
    }

    Connection connect() throws SQLException {
        return DriverManager.getConnection(url, user, password);
    }

    void initialize() throws SQLException, IOException {
        try (Connection connection = connect()) {
            connection.setAutoCommit(false);
            try (Statement statement = connection.createStatement()) {
                statement.execute("CREATE SCHEMA IF NOT EXISTS library");
                statement.execute("""
                    CREATE TABLE IF NOT EXISTS library.schema_history (
                        version INTEGER PRIMARY KEY,
                        applied_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
                    )
                    """);
                boolean installed;
                try (ResultSet result = statement.executeQuery(
                        "SELECT 1 FROM library.schema_history WHERE version = 1")) {
                    installed = result.next();
                }
                if (!installed) {
                    runScript(statement, "/schema.sql");
                    runScript(statement, "/seed.sql");
                    statement.executeUpdate("INSERT INTO library.schema_history (version) VALUES (1)");
                }
                connection.commit();
            } catch (SQLException | IOException e) {
                connection.rollback();
                throw e;
            }
        }
    }

    private void runScript(Statement statement, String file) throws SQLException, IOException {
        // The bundled scripts contain plain statements with semicolon delimiters.
        try (InputStream input = Database.class.getResourceAsStream(file)) {
            if (input == null) {
                throw new IOException("Missing SQL resource " + file);
            }
            String script = new String(input.readAllBytes(), StandardCharsets.UTF_8);
            for (String sql : script.split(";")) {
                if (!sql.isBlank()) {
                    statement.execute(sql);
                }
            }
        }
    }
}
