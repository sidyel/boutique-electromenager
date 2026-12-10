import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { firstValueFrom } from 'rxjs';

import { ChoixCreneau, CreneauxPanier, FicheRendezVous } from './modeles-rendez-vous';

/**
 * Rendez-vous côté client. Les trois accès (lien de suivi, espace client, lien des e-mails) ont la même forme : seule
 * l'adresse de base change. `null` : la commande n'a pas, ou plus, d'installation à planifier.
 */
@Injectable({ providedIn: 'root' })
export class RendezVousService {
  private readonly http = inject(HttpClient);

  creneauxPanier(zoneId: number): Promise<CreneauxPanier> {
    return firstValueFrom(this.http.get<CreneauxPanier>(`/api/panier/creneaux?zone=${zoneId}`));
  }

  lire(base: string): Promise<FicheRendezVous | null> {
    return firstValueFrom(this.http.get<FicheRendezVous | null>(base));
  }

  choisir(base: string, choix: ChoixCreneau): Promise<FicheRendezVous | null> {
    return firstValueFrom(this.http.put<FicheRendezVous | null>(base, choix));
  }

  annuler(base: string): Promise<FicheRendezVous | null> {
    return firstValueFrom(this.http.delete<FicheRendezVous | null>(base));
  }
}
