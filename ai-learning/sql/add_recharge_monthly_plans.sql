CREATE TABLE IF NOT EXISTS t_recharge_publication (
    scope_id BIGINT NOT NULL,
    audience VARCHAR(20) NOT NULL,
    durations VARCHAR(16) NOT NULL,
    PRIMARY KEY (scope_id, audience)
);

ALTER TABLE t_recharge_order ADD COLUMN months INT NULL AFTER days;
