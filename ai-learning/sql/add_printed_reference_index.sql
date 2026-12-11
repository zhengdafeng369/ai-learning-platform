-- Python worker uses these indexes. They contain verified printed materials only.
CREATE TABLE IF NOT EXISTS t_printed_paper_reference (
    edition_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    subject VARCHAR(50) NOT NULL,
    normalized_title VARCHAR(200) NOT NULL,
    material JSON NOT NULL,
    PRIMARY KEY (edition_hash),
    KEY idx_printed_paper_title (subject, normalized_title)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE IF NOT EXISTS t_printed_paper_fragment (
    subject VARCHAR(50) NOT NULL,
    fragment_hash CHAR(40) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    edition_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    PRIMARY KEY (subject, fragment_hash, edition_hash),
    KEY idx_printed_fragment_edition (edition_hash)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE IF NOT EXISTS t_shared_question_fragment (
    subject VARCHAR(50) NOT NULL,
    fragment_hash CHAR(40) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    content_hash CHAR(40) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    PRIMARY KEY (subject, fragment_hash, content_hash)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
