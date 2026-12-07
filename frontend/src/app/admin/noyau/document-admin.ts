/**
 * La caméra (lecteur de codes-barres) n'est permise que par la réponse d'une adresse /admin (nginx, Permissions-Policy). Or
 * la politique est celle du document ouvert au départ : arrivé depuis la connexion publique sans rechargement, le
 * lecteur resterait bloqué. L'administration recharge alors la page une fois.
 */
export function documentOuvertHorsAdmin(fenetre: Window | null): boolean {
  const entree = fenetre?.performance?.getEntriesByType?.('navigation')[0];
  if (!entree?.name) return false;
  return !/^\/admin(\/|$)/.test(new URL(entree.name).pathname);
}
