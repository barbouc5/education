import { RobotWorkflowHttpError } from '../../core/services/robot-workflow-http';

export function executionError(error: unknown): string {
  if (!(error instanceof RobotWorkflowHttpError)) return 'Le résultat n’est pas confirmé. Rechargez explicitement les données.';
  const detail = `(${error.code}, HTTP ${error.status})`;
  if (error.status === 401) return `Authentification refusée ${detail}. Vérifiez votre authentification et les autorisations côté serveur.`;
  if (error.status === 403) return `Accès refusé par le serveur ${detail}.`;
  if (error.status === 404) return `Exécution ou rapport introuvable ${detail}.`;
  if (error.status === 409) return `Le serveur a refusé l’opération pour conflit ou intégrité ${detail}.`;
  if (error.status === 0) return 'Connexion interrompue ; le résultat reste incertain.';
  return `Opération indisponible ${detail}.`;
}
