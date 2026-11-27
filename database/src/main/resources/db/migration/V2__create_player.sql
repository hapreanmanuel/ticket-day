CREATE TABLE player
(
    player_id  BIGINT       NOT NULL AUTO_INCREMENT,
    email      VARCHAR(255) NOT NULL,
    created_at DATETIME(3)  NOT NULL,
    PRIMARY KEY (player_id),
    UNIQUE KEY uk_player_email (email)
);

-- tickets sold in the app belong to a player; retail tickets have none
ALTER TABLE ticket
    ADD COLUMN player_id BIGINT NULL AFTER draw_id,
    ADD KEY ix_ticket_player (player_id),
    ADD CONSTRAINT fk_ticket_player FOREIGN KEY (player_id) REFERENCES player (player_id);
