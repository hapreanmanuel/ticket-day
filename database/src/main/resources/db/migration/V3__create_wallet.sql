-- a player's money at the broker, in cents
CREATE TABLE wallet
(
    player_id     BIGINT NOT NULL,
    balance_cents BIGINT NOT NULL,
    PRIMARY KEY (player_id),
    CONSTRAINT fk_wallet_player FOREIGN KEY (player_id) REFERENCES player (player_id)
);
