import { inject } from '@angular/core';
import { CanActivateFn, Router } from '@angular/router';

import { SessionService } from '../noyau/auth/session.service';

/** Espace technicien : son propre compte (second facteur déjà passé), sinon la page de connexion de l'équipe. */
export const gardeTechnicien: CanActivateFn = async () => {
  const session = inject(SessionService);
  const router = inject(Router);
  await session.restaurer();
  if (session.utilisateur()?.role === 'TECHNICIEN') return true;
  return router.createUrlTree(['/admin/connexion'], { queryParams: { retour: '/technicien' } });
};
