export interface Eleve {
  id: number;
  numeroEleve?: string;
  nom: string;
  prenom?: string;
  sexe?: string;
  dateNaissance?: string;
  email?: string;
  actif?: boolean;
  moyenne?: number;
  absences?: number;
  classeLibelle?: string;
  risque?: 'faible' | 'moyen' | 'eleve';
}

export interface Classe {
  id: number;
  code: string;
  libelle: string;
  anneeScolaireCode?: string;
  etablissementNom?: string;
  filiereNom?: string;
  degreNom?: string;
  effectif?: number;
  moyenne?: number;
}

export interface Enseignant {
  id: number;
  matricule?: string;
  nom: string;
  prenom?: string;
  email?: string;
  actif?: boolean;
  matieres?: string[];
  chargeHebdo?: number;
}

export interface Cours {
  id: number;
  code: string;
  nom: string;
  coefficient?: number;
  enseignantNom?: string;
  classeLibelle?: string;
  horaire?: string;
}

export interface Note {
  id: number;
  scolariteId?: number;
  coursId?: number;
  coursNom?: string;
  periodeId?: number;
  periodeLibelle?: string;
  dateNote?: string;
  valeur: number;
  coefficient?: number;
  commentaire?: string;
  eleveNomComplet?: string;
}

export interface Absence {
  id: number;
  scolariteId?: number;
  eleveNomComplet?: string;
  classeLibelle?: string;
  dateAbsence: string;
  motif?: string;
  justifiee?: boolean;
}

export interface Bulletin {
  id: number;
  scolariteId?: number;
  eleveNomComplet?: string;
  classeLibelle?: string;
  periodeLibelle?: string;
  moyenneGenerale?: number;
  commentaireGeneral?: string;
  dateGeneration?: string;
  matieres?: BulletinMatiere[];
}

export interface BulletinMatiere {
  id: number;
  coursNom?: string;
  moyenne?: number;
  commentaire?: string;
}

export interface DashboardStats {
  students: number;
  classes: number;
  teachers: number;
  absences: number;
  notes: number;
  average: number;
  generatedReports: number;
  atRisk: number;
}

export interface AiInsight {
  title: string;
  level: 'info' | 'warning' | 'critical';
  description: string;
}
