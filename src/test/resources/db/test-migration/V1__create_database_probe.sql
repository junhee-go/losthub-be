CREATE TABLE database_probe (
    message VARCHAR(50) NOT NULL
);

INSERT INTO database_probe (message) VALUES ('migration-applied');
