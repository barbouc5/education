export interface CommentaireRequest {
  nomEleve: string;
  moyenne: number;
  matiere: string;
  nbAbsences: number;
}

export interface CommentaireResponse {
  commentaire: string;
}
