-- what the draw's settlement awarded the ticket, in cents; empty until the draw is settled
ALTER TABLE ticket
    ADD COLUMN prize_cents BIGINT NULL;
