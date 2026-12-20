-- When each board last crawled successfully. The closure sweep closes a posting only once it has
-- been absent from the last three of these, so the table keeps just the latest few per board.
CREATE TABLE crawl_board_success (
    -- The board, "<provider>:<boardToken>".
    source     text        NOT NULL,
    -- When the successful crawl started.
    crawled_at timestamptz NOT NULL,
    PRIMARY KEY (source, crawled_at)
);
