CREATE TABLE app_user (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    login_name VARCHAR(40) NOT NULL UNIQUE,
    display_name VARCHAR(80) NOT NULL,
    password_hash VARCHAR(120) NOT NULL,
    role VARCHAR(16) NOT NULL CHECK (role IN ('STUDENT', 'LIBRARIAN', 'ADMIN')),
    status VARCHAR(16) NOT NULL DEFAULT 'ENABLED' CHECK (status IN ('ENABLED', 'DISABLED')),
    auth_version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;

CREATE TABLE book_category (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    name VARCHAR(60) NOT NULL UNIQUE,
    sort_order INTEGER NOT NULL CHECK (sort_order >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;

CREATE TABLE book (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    category_id BIGINT NOT NULL,
    isbn VARCHAR(13) UNIQUE,
    title VARCHAR(200) NOT NULL,
    author VARCHAR(140) NOT NULL,
    summary TEXT,
    toc_summary TEXT,
    cover_path VARCHAR(500),
    shelf_location VARCHAR(80) NOT NULL,
    stock_total INTEGER NOT NULL CHECK (stock_total >= 0),
    stock_available INTEGER NOT NULL,
    status VARCHAR(16) NOT NULL CHECK (status IN ('ACTIVE', 'ARCHIVED')),
    content_version BIGINT NOT NULL DEFAULT 1,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    FOREIGN KEY (category_id) REFERENCES book_category(id),
    CHECK (stock_available BETWEEN 0 AND stock_total),
    INDEX book_category_status_idx (category_id, status, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;

CREATE TABLE loan (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    student_id BIGINT NOT NULL,
    book_id BIGINT NOT NULL,
    checkout_by BIGINT NOT NULL,
    checkout_request_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL UNIQUE,
    borrowed_at TIMESTAMP(6) NOT NULL,
    due_at TIMESTAMP(6) NOT NULL,
    returned_at TIMESTAMP(6) NULL,
    returned_by BIGINT,
    active_book_id BIGINT,
    FOREIGN KEY (student_id) REFERENCES app_user(id),
    FOREIGN KEY (book_id) REFERENCES book(id),
    FOREIGN KEY (checkout_by) REFERENCES app_user(id),
    FOREIGN KEY (returned_by) REFERENCES app_user(id),
    UNIQUE (student_id, active_book_id),
    CHECK (due_at > borrowed_at),
    CHECK (
        (returned_at IS NULL AND returned_by IS NULL AND active_book_id IS NOT NULL AND active_book_id = book_id)
        OR (returned_at IS NOT NULL AND returned_by IS NOT NULL AND active_book_id IS NULL)
    ),
    INDEX loan_student_history_idx (student_id, borrowed_at, id),
    INDEX loan_book_idx (book_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;

CREATE TABLE audit_log (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    actor_id BIGINT NOT NULL,
    action VARCHAR(40) NOT NULL,
    target_type VARCHAR(30) NOT NULL,
    target_id BIGINT NOT NULL,
    detail VARCHAR(400),
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    FOREIGN KEY (actor_id) REFERENCES app_user(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;

CREATE TABLE daily_pick (
    pick_date DATE NOT NULL,
    book_id BIGINT NOT NULL,
    note VARCHAR(240) NOT NULL,
    sort_order INTEGER NOT NULL CHECK (sort_order >= 0),
    PRIMARY KEY (pick_date, book_id),
    FOREIGN KEY (book_id) REFERENCES book(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;

CREATE TABLE announcement (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    title VARCHAR(140) NOT NULL,
    body TEXT NOT NULL,
    published_at TIMESTAMP(6) NULL,
    updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    INDEX announcement_published_idx (published_at, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_cs;
