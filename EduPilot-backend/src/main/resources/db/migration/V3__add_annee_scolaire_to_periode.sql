ALTER TABLE periode ADD COLUMN annee_scolaire_id BIGINT REFERENCES annee_scolaire(id);

UPDATE periode SET annee_scolaire_id = 1;
