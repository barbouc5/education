export interface CommentaireRequest {
  nomEleve: string;
  moyenne: number;
  matiere: string;
}

export interface CommentaireResponse {
  commentaire: string;
}
