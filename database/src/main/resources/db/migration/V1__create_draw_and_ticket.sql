CREATE TABLE draw
(
    draw_id        BIGINT      NOT NULL AUTO_INCREMENT,
    game           VARCHAR(32) NOT NULL,
    draw_at        DATETIME(3) NOT NULL,
    sales_close_at DATETIME(3) NOT NULL,
    PRIMARY KEY (draw_id)
);

CREATE TABLE ticket
(
    ticket_id     BIGINT      NOT NULL AUTO_INCREMENT,
    draw_id       BIGINT      NOT NULL,
    -- APP for tickets sold in the app, or the retail partner's code
    sales_channel VARCHAR(32) NOT NULL,
    -- the order id in the app, or the partner's own ticket reference
    channel_ref   VARCHAR(64) NOT NULL,
    numbers       VARCHAR(32) NOT NULL,
    stake_cents   BIGINT      NOT NULL,
    sold_at       DATETIME(3) NOT NULL,
    PRIMARY KEY (ticket_id),
    UNIQUE KEY uk_ticket_channel_ref (sales_channel, channel_ref),
    CONSTRAINT fk_ticket_draw FOREIGN KEY (draw_id) REFERENCES draw (draw_id)
);
