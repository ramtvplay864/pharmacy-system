CREATE TABLE IF NOT EXIST orders {
    id SERIAL PRIMARY KEY,
    customer_id INTERGER NOT NULL,
    medicine TEXT NOT NULL,
    dosage TEXT NOT NULL,
    quantity INTERGER NOT NULL DEFAULT 0,
    paid BOOLEAN NOT NULL DEFAULT FALSE
    };