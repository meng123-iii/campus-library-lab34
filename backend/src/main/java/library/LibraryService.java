package library;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;

final class LibraryService {
    static final class RequestError extends RuntimeException {
        final int status;

        RequestError(int status, String message) {
            super(message);
            this.status = status;
        }
    }

    record LoanView(String today, List<Repository.Loan> loans) {}
    record Receipt(int id, String date) {}

    @FunctionalInterface
    private interface Transaction<T> {
        T run(Connection connection) throws SQLException;
    }

    private static final ZoneId LOCAL_ZONE = ZoneId.of("Asia/Shanghai");
    private final Database database;
    private final Repository repository = new Repository();

    LibraryService(Database database) {
        this.database = database;
    }

    String databaseVersion() throws SQLException {
        try (Connection conn = database.connect()) {
            return repository.version(conn);
        }
    }

    Repository.Catalog catalog(String query, String category, boolean available) throws SQLException {
        if (query.length() > 100 || category.length() > 24) {
            throw new RequestError(400, "检索条件过长。");
        }
        return transact(Connection.TRANSACTION_REPEATABLE_READ,
                conn -> repository.catalog(conn, query, category, available));
    }

    List<Repository.Reader> readers() throws SQLException {
        try (Connection conn = database.connect()) {
            return repository.readers(conn);
        }
    }

    LoanView loans(String status) throws SQLException {
        if (!Set.of("all", "active", "overdue", "returned").contains(status)) {
            throw new RequestError(400, "借阅状态无效。");
        }
        LocalDate today = LocalDate.now(LOCAL_ZONE);
        try (Connection conn = database.connect()) {
            return new LoanView(today.toString(), repository.loans(conn, status, today));
        }
    }

    Receipt borrow(int bookId, int readerId) throws SQLException {
        return transact(Connection.TRANSACTION_READ_COMMITTED, conn -> {
            if (!repository.readerExists(conn, readerId)) {
                throw new RequestError(404, "未找到此读者。");
            }
            // Serialize stock changes and duplicate checks for this book.
            Integer stock = repository.lockBook(conn, bookId);
            if (stock == null) {
                throw new RequestError(404, "未找到此图书。");
            }
            if (repository.hasActiveLoan(conn, bookId, readerId)) {
                throw new RequestError(409, "此读者已经借出这本书，请先归还。");
            }
            if (stock == 0) {
                throw new RequestError(409, "这本书目前无可借库存。");
            }
            LocalDate today = LocalDate.now(LOCAL_ZONE);
            LocalDate due = today.plusDays(14);
            int id = repository.insertLoan(conn, bookId, readerId, today, due);
            repository.changeStock(conn, bookId, -1);
            return new Receipt(id, due.toString());
        });
    }

    Receipt giveBack(int loanId) throws SQLException {
        return transact(Connection.TRANSACTION_READ_COMMITTED, conn -> {
            Integer bookId = repository.findBookForLoan(conn, loanId);
            if (bookId == null) {
                throw new RequestError(404, "未找到此借阅记录。");
            }
            // Acquire the same lock as borrowing before touching the loan.
            repository.lockBook(conn, bookId);
            LocalDate today = LocalDate.now(LOCAL_ZONE);
            if (!repository.markReturned(conn, loanId, today)) {
                throw new RequestError(409, "这条借阅记录已经归还。");
            }
            repository.changeStock(conn, bookId, 1);
            return new Receipt(loanId, today.toString());
        });
    }

    private <T> T transact(int isolation, Transaction<T> operation) throws SQLException {
        try (Connection conn = database.connect()) {
            conn.setTransactionIsolation(isolation);
            conn.setAutoCommit(false);
            try {
                T result = operation.run(conn);
                conn.commit();
                return result;
            } catch (SQLException | RuntimeException e) {
                try {
                    conn.rollback();
                } catch (SQLException rollbackError) {
                    e.addSuppressed(rollbackError);
                }
                throw e;
            }
        }
    }
}
