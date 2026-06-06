-- =====================================================
-- SCHOLAR AI
-- Modèle de données Education / EdTech
-- PostgreSQL 15+
-- =====================================================

SET search_path TO scholar_ai;

-- =====================================================
-- ETABLISSEMENT
-- =====================================================

CREATE TABLE etablissement (
    id BIGSERIAL PRIMARY KEY,
    code VARCHAR(20) UNIQUE NOT NULL,
    nom VARCHAR(200) NOT NULL,
    adresse VARCHAR(500),
    actif BOOLEAN DEFAULT TRUE,
    date_creation TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);

-- =====================================================
-- FILIERE
-- =====================================================

CREATE TABLE filiere (
    id BIGSERIAL PRIMARY KEY,
    code VARCHAR(20) UNIQUE NOT NULL,
    nom VARCHAR(200) NOT NULL,
    description TEXT
);

-- =====================================================
-- DEGRE
-- =====================================================

CREATE TABLE degre (
    id BIGSERIAL PRIMARY KEY,
    code VARCHAR(20) UNIQUE NOT NULL,
    nom VARCHAR(100) NOT NULL,
    niveau INTEGER NOT NULL
);

-- =====================================================
-- OFFRE DE FORMATION
-- =====================================================

CREATE TABLE offre_formation (
    id BIGSERIAL PRIMARY KEY,

    etablissement_id BIGINT NOT NULL,
    filiere_id BIGINT NOT NULL,
    degre_id BIGINT NOT NULL,

    date_creation TIMESTAMP DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_offre_etablissement
        FOREIGN KEY (etablissement_id)
        REFERENCES etablissement(id),

    CONSTRAINT fk_offre_filiere
        FOREIGN KEY (filiere_id)
        REFERENCES filiere(id),

    CONSTRAINT fk_offre_degre
        FOREIGN KEY (degre_id)
        REFERENCES degre(id)
);

-- =====================================================
-- ANNEE SCOLAIRE
-- =====================================================

CREATE TABLE annee_scolaire (
    id BIGSERIAL PRIMARY KEY,

    code VARCHAR(20) UNIQUE NOT NULL,

    date_debut DATE NOT NULL,
    date_fin DATE NOT NULL,

    active BOOLEAN DEFAULT FALSE
);

-- =====================================================
-- CLASSE
-- =====================================================

CREATE TABLE classe (
    id BIGSERIAL PRIMARY KEY,

    code VARCHAR(50) NOT NULL,
    libelle VARCHAR(100) NOT NULL,

    offre_formation_id BIGINT NOT NULL,
    annee_scolaire_id BIGINT NOT NULL,

    CONSTRAINT fk_classe_offre
        FOREIGN KEY (offre_formation_id)
        REFERENCES offre_formation(id),

    CONSTRAINT fk_classe_annee
        FOREIGN KEY (annee_scolaire_id)
        REFERENCES annee_scolaire(id)
);

-- =====================================================
-- ELEVE
-- =====================================================

CREATE TABLE eleve (
    id BIGSERIAL PRIMARY KEY,

    numero_eleve VARCHAR(50) UNIQUE,

    nom VARCHAR(100) NOT NULL,
    prenom VARCHAR(100) NOT NULL,

    sexe CHAR(1),

    date_naissance DATE,

    email VARCHAR(200),

    actif BOOLEAN DEFAULT TRUE,

    date_creation TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);

-- =====================================================
-- ENSEIGNANT
-- =====================================================

CREATE TABLE enseignant (
    id BIGSERIAL PRIMARY KEY,

    matricule VARCHAR(50) UNIQUE,

    nom VARCHAR(100) NOT NULL,
    prenom VARCHAR(100) NOT NULL,

    email VARCHAR(200),

    actif BOOLEAN DEFAULT TRUE
);

-- =====================================================
-- COURS
-- =====================================================

CREATE TABLE cours (
    id BIGSERIAL PRIMARY KEY,

    code VARCHAR(20) UNIQUE NOT NULL,

    nom VARCHAR(200) NOT NULL,

    coefficient NUMERIC(5,2) DEFAULT 1.00
);

-- =====================================================
-- SCOLARITE
-- =====================================================

CREATE TABLE scolarite (
    id BIGSERIAL PRIMARY KEY,

    eleve_id BIGINT NOT NULL,

    classe_id BIGINT NOT NULL,

    date_entree DATE,

    date_sortie DATE,

    statut VARCHAR(50),

    CONSTRAINT fk_scolarite_eleve
        FOREIGN KEY (eleve_id)
        REFERENCES eleve(id),

    CONSTRAINT fk_scolarite_classe
        FOREIGN KEY (classe_id)
        REFERENCES classe(id)
);

-- =====================================================
-- AFFECTATION COURS
-- =====================================================

CREATE TABLE affectation_cours (
    id BIGSERIAL PRIMARY KEY,

    cours_id BIGINT NOT NULL,

    enseignant_id BIGINT NOT NULL,

    classe_id BIGINT NOT NULL,

    etablissement_id BIGINT NOT NULL,

    CONSTRAINT fk_affectation_cours
        FOREIGN KEY (cours_id)
        REFERENCES cours(id),

    CONSTRAINT fk_affectation_enseignant
        FOREIGN KEY (enseignant_id)
        REFERENCES enseignant(id),

    CONSTRAINT fk_affectation_classe
        FOREIGN KEY (classe_id)
        REFERENCES classe(id),

    CONSTRAINT fk_affectation_etablissement
        FOREIGN KEY (etablissement_id)
        REFERENCES etablissement(id)
);

-- =====================================================
-- PERIODE
-- =====================================================

CREATE TABLE periode (
    id BIGSERIAL PRIMARY KEY,

    code VARCHAR(20),

    libelle VARCHAR(100),

    date_debut DATE,

    date_fin DATE
);

-- =====================================================
-- NOTE
-- =====================================================

CREATE TABLE note (
    id BIGSERIAL PRIMARY KEY,

    scolarite_id BIGINT NOT NULL,

    cours_id BIGINT NOT NULL,

    periode_id BIGINT,

    date_note DATE,

    valeur NUMERIC(5,2) NOT NULL,

    coefficient NUMERIC(5,2) DEFAULT 1.00,

    commentaire TEXT,

    CONSTRAINT fk_note_scolarite
        FOREIGN KEY (scolarite_id)
        REFERENCES scolarite(id),

    CONSTRAINT fk_note_cours
        FOREIGN KEY (cours_id)
        REFERENCES cours(id),

    CONSTRAINT fk_note_periode
        FOREIGN KEY (periode_id)
        REFERENCES periode(id)
);

-- =====================================================
-- ABSENCE
-- =====================================================

CREATE TABLE absence (
    id BIGSERIAL PRIMARY KEY,

    scolarite_id BIGINT NOT NULL,

    date_absence DATE NOT NULL,

    motif VARCHAR(500),

    justifiee BOOLEAN DEFAULT FALSE,

    CONSTRAINT fk_absence_scolarite
        FOREIGN KEY (scolarite_id)
        REFERENCES scolarite(id)
);

-- =====================================================
-- COMMENTAIRE IA
-- =====================================================

CREATE TABLE commentaire_ia (
    id BIGSERIAL PRIMARY KEY,

    scolarite_id BIGINT NOT NULL,

    cours_id BIGINT,

    date_generation TIMESTAMP DEFAULT CURRENT_TIMESTAMP,

    modele_ia VARCHAR(100),

    prompt TEXT,

    commentaire TEXT,

    CONSTRAINT fk_commentaire_scolarite
        FOREIGN KEY (scolarite_id)
        REFERENCES scolarite(id),

    CONSTRAINT fk_commentaire_cours
        FOREIGN KEY (cours_id)
        REFERENCES cours(id)
);

-- =====================================================
-- BULLETIN
-- =====================================================

CREATE TABLE bulletin (
    id BIGSERIAL PRIMARY KEY,

    scolarite_id BIGINT NOT NULL,

    periode_id BIGINT NOT NULL,

    moyenne_generale NUMERIC(5,2),

    commentaire_general TEXT,

    date_generation TIMESTAMP DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_bulletin_scolarite
        FOREIGN KEY (scolarite_id)
        REFERENCES scolarite(id),

    CONSTRAINT fk_bulletin_periode
        FOREIGN KEY (periode_id)
        REFERENCES periode(id)
);

-- =====================================================
-- BULLETIN MATIERE
-- =====================================================

CREATE TABLE bulletin_matiere (
    id BIGSERIAL PRIMARY KEY,

    bulletin_id BIGINT NOT NULL,

    cours_id BIGINT NOT NULL,

    moyenne NUMERIC(5,2),

    commentaire TEXT,

    CONSTRAINT fk_bulletin_matiere_bulletin
        FOREIGN KEY (bulletin_id)
        REFERENCES bulletin(id)
        ON DELETE CASCADE,

    CONSTRAINT fk_bulletin_matiere_cours
        FOREIGN KEY (cours_id)
        REFERENCES cours(id)
);

-- =====================================================
-- INDEXES
-- =====================================================

CREATE INDEX idx_eleve_nom
ON eleve(nom);

CREATE INDEX idx_eleve_prenom
ON eleve(prenom);

CREATE INDEX idx_note_scolarite
ON note(scolarite_id);

CREATE INDEX idx_note_cours
ON note(cours_id);

CREATE INDEX idx_absence_scolarite
ON absence(scolarite_id);

CREATE INDEX idx_commentaire_scolarite
ON commentaire_ia(scolarite_id);

CREATE INDEX idx_bulletin_scolarite
ON bulletin(scolarite_id);

commit ;
