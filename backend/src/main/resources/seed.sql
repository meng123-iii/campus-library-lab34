INSERT INTO library.readers (code, name)
VALUES ('DEMO-001', '林晓'), ('DEMO-002', '周宁'), ('DEMO-003', '许一帆');

INSERT INTO library.books (title, author, category, total_stock, available_stock)
VALUES
    ('数据库系统概念', 'Abraham Silberschatz 等', '计算机', 4, 3),
    ('计算机网络：自顶向下方法', 'James Kurose 等', '计算机', 3, 3),
    ('乡土中国', '费孝通', '人文社科', 2, 2),
    ('三体', '刘慈欣', '文学', 1, 0),
    ('时间简史', 'Stephen Hawking', '自然科学', 3, 3),
    ('小王子', 'Antoine de Saint-Exupéry', '文学', 4, 4),
    ('设计中的设计', '原研哉', '艺术设计', 2, 2),
    ('编码：隐匿在计算机软硬件背后的语言', 'Charles Petzold', '计算机', 5, 5);

INSERT INTO library.loans (book_id, reader_id, borrowed_on, due_on, returned_on)
SELECT b.id, r.id, CURRENT_DATE - 3, CURRENT_DATE + 11, NULL
FROM library.books b CROSS JOIN library.readers r
WHERE b.title = '数据库系统概念' AND r.code = 'DEMO-001';

INSERT INTO library.loans (book_id, reader_id, borrowed_on, due_on, returned_on)
SELECT b.id, r.id, CURRENT_DATE - 16, CURRENT_DATE - 2, NULL
FROM library.books b CROSS JOIN library.readers r
WHERE b.title = '三体' AND r.code = 'DEMO-002';

INSERT INTO library.loans (book_id, reader_id, borrowed_on, due_on, returned_on)
SELECT b.id, r.id, CURRENT_DATE - 12, CURRENT_DATE + 2, CURRENT_DATE - 4
FROM library.books b CROSS JOIN library.readers r
WHERE b.title = '小王子' AND r.code = 'DEMO-003';
