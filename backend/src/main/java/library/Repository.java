package library;

import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

final class Repository {
    record Book(int id, String title, String author, String category, int totalStock, int availableStock) {}
    record Reader(int id, String code, String name) {}
    record Statistics(long titles, long available, long borrowed) {}
    record Loan(int id, String title, String readerName, String readerCode,
                String borrowedOn, String dueOn, String returnedOn) {}
    record Catalog(Statistics stats, List<String> categories, List<Book> books) {}

    String version(Connection conn) throws SQLException {
        try (Statement statement = conn.createStatement();
             ResultSet rows = statement.executeQuery("SELECT version()")) {
            rows.next();
            return rows.getString(1);
        }
    }

    Catalog catalog(Connection conn, String query, String category, boolean availableOnly) throws SQLException {
        Statistics stats;
        try (Statement statement = conn.createStatement();
             ResultSet rows = statement.executeQuery("""
                 SELECT COUNT(*), COALESCE(SUM(available_stock), 0),
                        COALESCE(SUM(total_stock - available_stock), 0)
                 FROM library.books
                 """)) {
            rows.next();
            stats = new Statistics(rows.getLong(1), rows.getLong(2), rows.getLong(3));
        }
        List<String> categories = new ArrayList<>();
        try (Statement statement = conn.createStatement();
             ResultSet rows = statement.executeQuery("SELECT DISTINCT category FROM library.books ORDER BY category")) {
            while (rows.next()) {
                categories.add(rows.getString(1));
            }
        }
        String sql = """
            SELECT id, title, author, category, total_stock, available_stock
            FROM library.books
            WHERE (? OR strpos(lower(title), lower(?)) > 0 OR strpos(lower(author), lower(?)) > 0)
              AND (? OR category = ?)
              AND (NOT ? OR available_stock > 0)
            ORDER BY id
            """;
        List<Book> books = new ArrayList<>();
        try (PreparedStatement statement = conn.prepareStatement(sql)) {
            statement.setBoolean(1, query.isEmpty());
            statement.setString(2, query);
            statement.setString(3, query);
            statement.setBoolean(4, category.isEmpty());
            statement.setString(5, category);
            statement.setBoolean(6, availableOnly);
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    books.add(new Book(rows.getInt(1), rows.getString(2), rows.getString(3),
                            rows.getString(4), rows.getInt(5), rows.getInt(6)));
                }
            }
        }
        return new Catalog(stats, categories, books);
    }

    List<Reader> readers(Connection conn) throws SQLException {
        List<Reader> result = new ArrayList<>();
        try (Statement statement = conn.createStatement();
             ResultSet rows = statement.executeQuery("SELECT id, code, name FROM library.readers ORDER BY id")) {
            while (rows.next()) {
                result.add(new Reader(rows.getInt(1), rows.getString(2), rows.getString(3)));
            }
        }
        return result;
    }

    List<Loan> loans(Connection conn, String status, LocalDate today) throws SQLException {
        String where = switch (status) {
            case "active" -> "WHERE l.returned_on IS NULL";
            case "overdue" -> "WHERE l.returned_on IS NULL AND l.due_on < ?";
            case "returned" -> "WHERE l.returned_on IS NOT NULL";
            default -> "";
        };
        List<Loan> result = new ArrayList<>();
        try (PreparedStatement statement = conn.prepareStatement("""
            SELECT l.id, b.title, r.name, r.code, l.borrowed_on, l.due_on, l.returned_on
            FROM library.loans l
            JOIN library.books b ON b.id = l.book_id
            JOIN library.readers r ON r.id = l.reader_id
            """ + where + " ORDER BY l.id DESC")) {
            if (status.equals("overdue")) {
                statement.setDate(1, Date.valueOf(today));
            }
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    result.add(new Loan(rows.getInt(1), rows.getString(2), rows.getString(3),
                            rows.getString(4), date(rows, 5), date(rows, 6), date(rows, 7)));
                }
            }
        }
        return result;
    }

    private String date(ResultSet rows, int index) throws SQLException {
        Date value = rows.getDate(index);
        return value == null ? null : value.toLocalDate().toString();
    }

    boolean readerExists(Connection conn, int readerId) throws SQLException {
        try (PreparedStatement st = conn.prepareStatement("SELECT 1 FROM library.readers WHERE id = ?")) {
            st.setInt(1, readerId);
            try (ResultSet row = st.executeQuery()) {
                return row.next();
            }
        }
    }

    Integer lockBook(Connection conn, int bookId) throws SQLException {
        try (PreparedStatement st = conn.prepareStatement(
                "SELECT available_stock FROM library.books WHERE id = ? FOR UPDATE")) {
            st.setInt(1, bookId);
            try (ResultSet row = st.executeQuery()) {
                return row.next() ? row.getInt(1) : null;
            }
        }
    }

    boolean hasActiveLoan(Connection conn, int bookId, int readerId) throws SQLException {
        try (PreparedStatement st = conn.prepareStatement("""
            SELECT 1 FROM library.loans WHERE book_id = ? AND reader_id = ? AND returned_on IS NULL
            """)) {
            st.setInt(1, bookId);
            st.setInt(2, readerId);
            try (ResultSet row = st.executeQuery()) {
                return row.next();
            }
        }
    }

    int insertLoan(Connection conn, int bookId, int readerId, LocalDate today, LocalDate due)
            throws SQLException {
        try (PreparedStatement st = conn.prepareStatement("""
            INSERT INTO library.loans (book_id, reader_id, borrowed_on, due_on)
            VALUES (?, ?, ?, ?) RETURNING id
            """)) {
            st.setInt(1, bookId);
            st.setInt(2, readerId);
            st.setDate(3, Date.valueOf(today));
            st.setDate(4, Date.valueOf(due));
            try (ResultSet row = st.executeQuery()) {
                row.next();
                return row.getInt(1);
            }
        }
    }

    Integer findBookForLoan(Connection conn, int loanId) throws SQLException {
        try (PreparedStatement st = conn.prepareStatement("SELECT book_id FROM library.loans WHERE id = ?")) {
            st.setInt(1, loanId);
            try (ResultSet row = st.executeQuery()) {
                return row.next() ? row.getInt(1) : null;
            }
        }
    }

    boolean markReturned(Connection conn, int loanId, LocalDate date) throws SQLException {
        try (PreparedStatement st = conn.prepareStatement("""
            UPDATE library.loans SET returned_on = ? WHERE id = ? AND returned_on IS NULL
            """)) {
            st.setDate(1, Date.valueOf(date));
            st.setInt(2, loanId);
            return st.executeUpdate() == 1;
        }
    }

    void changeStock(Connection conn, int bookId, int amount) throws SQLException {
        try (PreparedStatement st = conn.prepareStatement("""
            UPDATE library.books SET available_stock = available_stock + ? WHERE id = ?
            """)) {
            st.setInt(1, amount);
            st.setInt(2, bookId);
            st.executeUpdate();
        }
    }
}
