-- Insertion de données pour etablissement
INSERT INTO etablissement (nom, adresse, telephone, email) VALUES
('Lycée International', '123 Rue de l''Ecole', '0123456789', 'contact@lycee-international.com');

-- Insertion de données pour annee_scolaire
INSERT INTO annee_scolaire (code, libelle, date_debut, date_fin, actif) VALUES
('2023-2024', 'Année Scolaire 2023-2024', '2023-09-01', '2024-06-30', TRUE);

-- Insertion de données pour filiere
INSERT INTO filiere (nom, description) VALUES
('Scientifique', 'Filière axée sur les sciences exactes'),
('Littéraire', 'Filière axée sur les lettres et les sciences humaines'),
('Economique et Sociale', 'Filière axée sur l''économie et les sciences sociales');

-- Insertion de données pour degre
INSERT INTO degre (nom, niveau) VALUES
('Seconde', 10),
('Première', 11),
('Terminale', 12);

-- Insertion de données pour classe
INSERT INTO classe (code, libelle, filiere_id, degre_id, etablissement_id, annee_scolaire_id) VALUES
('2ndeA', 'Seconde A', 1, 1, 1, 1),
('1ereS', 'Première S', 1, 2, 1, 1),
('TleES', 'Terminale ES', 3, 3, 1, 1);

-- Insertion de données pour enseignant
INSERT INTO enseignant (matricule, nom, prenom, email, telephone, actif) VALUES
('ENS001', 'Dupont', 'Jean', 'jean.dupont@example.com', '0611223344', TRUE),
('ENS002', 'Martin', 'Sophie', 'sophie.martin@example.com', '0655667788', TRUE);

-- Insertion de données pour eleve
INSERT INTO eleve (numero_eleve, nom, prenom, sexe, date_naissance, email, telephone, adresse, actif) VALUES
('ELEV001', 'Leclerc', 'Alice', 'F', '2007-01-15', 'alice.leclerc@example.com', '0711223344', '1 Rue des Écoles', TRUE),
('ELEV002', 'Bernard', 'Paul', 'M', '2006-03-20', 'paul.bernard@example.com', '0755667788', '2 Avenue des Fleurs', TRUE),
('ELEV003', 'Dubois', 'Claire', 'F', '2007-09-05', 'claire.dubois@example.com', '0733445566', '3 Chemin Vert', TRUE);

-- Insertion de données pour cours
INSERT INTO cours (code, nom, coefficient, enseignant_id, classe_id) VALUES
('MATHS1', 'Mathématiques', 5, 1, 2),
('PHYCH1', 'Physique-Chimie', 4, 1, 2),
('FRAN1', 'Français', 3, 2, 1),
('HIST1', 'Histoire-Géographie', 3, 2, 3);

-- Insertion de données pour periode
INSERT INTO periode (code, libelle, date_debut, date_fin) VALUES
('T1', 'Trimestre 1', '2023-09-01', '2023-11-30'),
('T2', 'Trimestre 2', '2023-12-01', '2024-02-29'),
('T3', 'Trimestre 3', '2024-03-01', '2024-06-30');

-- Insertion de données pour scolarite
INSERT INTO scolarite (eleve_id, classe_id, annee_scolaire_id, date_inscription) VALUES
(1, 2, 1, '2023-09-01'), -- Alice Leclerc en 1ereS
(2, 1, 1, '2023-09-01'), -- Paul Bernard en 2ndeA
(3, 3, 1, '2023-09-01'); -- Claire Dubois en TleES

-- Insertion de données pour note
INSERT INTO note (scolarite_id, cours_id, periode_id, valeur, commentaire) VALUES
(1, 1, 1, 15.5, 'Très bon trimestre en Maths.'),
(1, 2, 1, 14.0, 'Bons résultats en Physique.'),
(2, 3, 1, 9.8, 'Des difficultés en Français, à revoir.'),
(3, 4, 1, 12.3, 'Résultats corrects en Histoire.');

-- Insertion de données pour absence
INSERT INTO absence (scolarite_id, date_absence, motif, justifiee) VALUES
(1, '2023-10-05', 'Maladie', TRUE),
(2, '2023-09-10', 'Rendez-vous médical', TRUE),
(2, '2023-09-11', 'Non justifiée', FALSE),
(3, '2023-11-20', 'Voyage scolaire', TRUE);
