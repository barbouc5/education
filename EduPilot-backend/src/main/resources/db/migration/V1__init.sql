CREATE TABLE etablissement (
    id BIGSERIAL PRIMARY KEY,
    nom VARCHAR(255) NOT NULL,
    adresse TEXT,
    telephone VARCHAR(50),
    email VARCHAR(255)
);

CREATE TABLE annee_scolaire (
    id BIGSERIAL PRIMARY KEY,
    code VARCHAR(50) NOT NULL UNIQUE,
    libelle VARCHAR(100) NOT NULL,
    date_debut DATE,
    date_fin DATE,
    actif BOOLEAN DEFAULT TRUE
);

CREATE TABLE filiere (
    id BIGSERIAL PRIMARY KEY,
    nom VARCHAR(255) NOT NULL,
    description TEXT
);

CREATE TABLE degre (
    id BIGSERIAL PRIMARY KEY,
    nom VARCHAR(100) NOT NULL,
    niveau INTEGER
);

CREATE TABLE classe (
    id BIGSERIAL PRIMARY KEY,
    code VARCHAR(50) NOT NULL UNIQUE,
    libelle VARCHAR(100) NOT NULL,
    filiere_id BIGINT REFERENCES filiere(id),
    degre_id BIGINT REFERENCES degre(id),
    etablissement_id BIGINT REFERENCES etablissement(id),
    annee_scolaire_id BIGINT REFERENCES annee_scolaire(id)
);

CREATE TABLE eleve (
    id BIGSERIAL PRIMARY KEY,
    numero_eleve VARCHAR(50) NOT NULL UNIQUE,
    nom VARCHAR(100) NOT NULL,
    prenom VARCHAR(100) NOT NULL,
    sexe VARCHAR(1),
    date_naissance DATE,
    email VARCHAR(255),
    telephone VARCHAR(50),
    adresse TEXT,
    actif BOOLEAN DEFAULT TRUE
);

CREATE TABLE enseignant (
    id BIGSERIAL PRIMARY KEY,
    matricule VARCHAR(50) NOT NULL UNIQUE,
    nom VARCHAR(100) NOT NULL,
    prenom VARCHAR(100) NOT NULL,
    email VARCHAR(255),
    telephone VARCHAR(50),
    actif BOOLEAN DEFAULT TRUE
);

CREATE TABLE cours (
    id BIGSERIAL PRIMARY KEY,
    code VARCHAR(50) NOT NULL UNIQUE,
    nom VARCHAR(255) NOT NULL,
    coefficient INTEGER DEFAULT 1,
    enseignant_id BIGINT REFERENCES enseignant(id),
    classe_id BIGINT REFERENCES classe(id)
);

CREATE TABLE scolarite (
    id BIGSERIAL PRIMARY KEY,
    eleve_id BIGINT REFERENCES eleve(id),
    classe_id BIGINT REFERENCES classe(id),
    annee_scolaire_id BIGINT REFERENCES annee_scolaire(id),
    date_inscription DATE DEFAULT CURRENT_DATE,
    UNIQUE(eleve_id, classe_id, annee_scolaire_id)
);

CREATE TABLE periode (
    id BIGSERIAL PRIMARY KEY,
    code VARCHAR(50) NOT NULL,
    libelle VARCHAR(100) NOT NULL,
    date_debut DATE,
    date_fin DATE
);

CREATE TABLE note (
    id BIGSERIAL PRIMARY KEY,
    scolarite_id BIGINT REFERENCES scolarite(id),
    cours_id BIGINT REFERENCES cours(id),
    periode_id BIGINT REFERENCES periode(id),
    valeur DECIMAL(4,2) NOT NULL,
    date_note DATE DEFAULT CURRENT_DATE,
    commentaire TEXT
);

CREATE TABLE absence (
    id BIGSERIAL PRIMARY KEY,
    scolarite_id BIGINT REFERENCES scolarite(id),
    date_absence DATE NOT NULL,
    motif TEXT,
    justifiee BOOLEAN DEFAULT FALSE
);
