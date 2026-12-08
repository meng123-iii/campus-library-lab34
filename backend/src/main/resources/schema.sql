CREATE TABLE IF NOT EXISTS library.books (
    id              SERIAL PRIMARY KEY,
    title           VARCHAR(120) NOT NULL,
    author          VARCHAR(100) NOT NULL,
    category        VARCHAR(24) NOT NULL,
    total_stock     INTEGER NOT NULL CHECK (total_stock > 0),
    available_stock INTEGER NOT NULL CHECK (available_stock BETWEEN 0 AND total_stock)
);

CREATE TABLE IF NOT EXISTS library.readers (
    id   SERIAL PRIMARY KEY,
    code VARCHAR(16) NOT NULL UNIQUE,
    name VARCHAR(40) NOT NULL
);

CREATE TABLE IF NOT EXISTS library.loans (
    id          SERIAL PRIMARY KEY,
    book_id     INTEGER NOT NULL REFERENCES library.books(id),
    reader_id   INTEGER NOT NULL REFERENCES library.readers(id),
    borrowed_on DATE NOT NULL,
    due_on      DATE NOT NULL CHECK (due_on >= borrowed_on),
    returned_on DATE CHECK (returned_on >= borrowed_on)
);

CREATE INDEX IF NOT EXISTS loans_book_reader_returned_idx
    ON library.loans (book_id, reader_id, returned_on);

CREATE INDEX IF NOT EXISTS loans_reader_idx ON library.loans (reader_id);
