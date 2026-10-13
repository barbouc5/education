import { Absence, AiInsight, Bulletin, Classe, Cours, DashboardStats, Eleve, Enseignant, Note } from '../models/scholar.models';

export const mockEleves: Eleve[] = [
  { id: 1, numeroEleve: 'ELV-2401', nom: 'Benali', prenom: 'Adam', email: 'adam.benali@scholar.local', actif: true, moyenne: 15.2, absences: 2, classeLibelle: 'MBA 1 - Alpha', risque: 'faible' },
  { id: 2, numeroEleve: 'ELV-2402', nom: 'Diallo', prenom: 'Sara', email: 'sara.diallo@scholar.local', actif: true, moyenne: 17.1, absences: 0, classeLibelle: 'MBA 1 - Alpha', risque: 'faible' },
  { id: 3, numeroEleve: 'ELV-2403', nom: 'Martin', prenom: 'Noe', email: 'noe.martin@scholar.local', actif: true, moyenne: 9.8, absences: 9, classeLibelle: 'MBA 2 - Strategy', risque: 'eleve' },
  { id: 4, numeroEleve: 'ELV-2404', nom: 'Keller', prenom: 'Lina', email: 'lina.keller@scholar.local', actif: true, moyenne: 12.6, absences: 4, classeLibelle: 'MBA 2 - Strategy', risque: 'moyen' }
];

export const mockClasses: Classe[] = [
  { id: 1, code: 'MBA1-A', libelle: 'MBA 1 - Alpha', anneeScolaireCode: '2026', filiereNom: 'Management', degreNom: 'MBA', effectif: 28, moyenne: 14.6 },
  { id: 2, code: 'MBA2-S', libelle: 'MBA 2 - Strategy', anneeScolaireCode: '2026', filiereNom: 'Business Strategy', degreNom: 'MBA', effectif: 24, moyenne: 13.8 },
  { id: 3, code: 'MBA2-D', libelle: 'MBA 2 - Data', anneeScolaireCode: '2026', filiereNom: 'Data & AI', degreNom: 'MBA', effectif: 22, moyenne: 15.9 }
];

export const mockEnseignants: Enseignant[] = [
  { id: 1, matricule: 'ENS-001', nom: 'Moreau', prenom: 'Camille', email: 'camille.moreau@scholar.local', actif: true, matieres: ['Finance', 'Pilotage'], chargeHebdo: 14 },
  { id: 2, matricule: 'ENS-002', nom: 'Nguyen', prenom: 'Hugo', email: 'hugo.nguyen@scholar.local', actif: true, matieres: ['Data', 'IA'], chargeHebdo: 16 },
  { id: 3, matricule: 'ENS-003', nom: 'Rossi', prenom: 'Elena', email: 'elena.rossi@scholar.local', actif: true, matieres: ['Leadership'], chargeHebdo: 10 }
];

export const mockCours: Cours[] = [
  { id: 1, code: 'FIN', nom: 'Finance strategique', coefficient: 2, enseignantNom: 'Camille Moreau', classeLibelle: 'MBA 1 - Alpha', horaire: 'Lun 09:00' },
  { id: 2, code: 'AIX', nom: 'IA appliquee', coefficient: 3, enseignantNom: 'Hugo Nguyen', classeLibelle: 'MBA 2 - Data', horaire: 'Mar 14:00' },
  { id: 3, code: 'LEAD', nom: 'Leadership executif', coefficient: 1.5, enseignantNom: 'Elena Rossi', classeLibelle: 'MBA 2 - Strategy', horaire: 'Jeu 11:00' }
];

export const mockNotes: Note[] = [
  { id: 1, eleveNomComplet: 'Adam Benali', coursNom: 'Finance strategique', periodeLibelle: 'Semestre 1', valeur: 15.5, coefficient: 2, dateNote: '2026-05-12', commentaire: 'Solide analyse.' },
  { id: 2, eleveNomComplet: 'Sara Diallo', coursNom: 'IA appliquee', periodeLibelle: 'Semestre 1', valeur: 18, coefficient: 3, dateNote: '2026-05-18', commentaire: 'Excellent raisonnement.' },
  { id: 3, eleveNomComplet: 'Noe Martin', coursNom: 'Leadership executif', periodeLibelle: 'Semestre 1', valeur: 8.5, coefficient: 1.5, dateNote: '2026-05-22', commentaire: 'Acquis fragiles.' }
];

export const mockAbsences: Absence[] = [
  { id: 1, eleveNomComplet: 'Noe Martin', classeLibelle: 'MBA 2 - Strategy', dateAbsence: '2026-05-21', motif: 'Non renseigne', justifiee: false },
  { id: 2, eleveNomComplet: 'Lina Keller', classeLibelle: 'MBA 2 - Strategy', dateAbsence: '2026-05-24', motif: 'Medical', justifiee: true },
  { id: 3, eleveNomComplet: 'Adam Benali', classeLibelle: 'MBA 1 - Alpha', dateAbsence: '2026-05-28', motif: 'Transport', justifiee: true }
];

export const mockBulletins: Bulletin[] = [
  { id: 1, eleveNomComplet: 'Adam Benali', classeLibelle: 'MBA 1 - Alpha', periodeLibelle: 'Semestre 1', moyenneGenerale: 15.2, dateGeneration: '2026-06-01', commentaireGeneral: 'Tres bonne dynamique et progression reguliere.' },
  { id: 2, eleveNomComplet: 'Sara Diallo', classeLibelle: 'MBA 1 - Alpha', periodeLibelle: 'Semestre 1', moyenneGenerale: 17.1, dateGeneration: '2026-06-01', commentaireGeneral: 'Excellence academique et forte autonomie.' },
  { id: 3, eleveNomComplet: 'Noe Martin', classeLibelle: 'MBA 2 - Strategy', periodeLibelle: 'Semestre 1', moyenneGenerale: 9.8, dateGeneration: '2026-06-01', commentaireGeneral: 'Accompagnement renforce recommande.' }
];

export const mockStats: DashboardStats = {
  students: 320,
  classes: 12,
  teachers: 34,
  absences: 47,
  notes: 1280,
  average: 14.8,
  generatedReports: 340,
  atRisk: 12
};

export const mockInsights: AiInsight[] = [
  { title: 'Risque de decrochage', level: 'critical', description: '3 eleves cumulent moyenne inferieure a 10 et absences non justifiees.' },
  { title: 'Progression notable', level: 'info', description: 'La classe MBA 2 - Data gagne 1.4 point sur les quatre dernieres evaluations.' },
  { title: 'Charge enseignant', level: 'warning', description: 'Deux enseignants depassent 16h hebdomadaires sur les cours prioritaires.' }
];
