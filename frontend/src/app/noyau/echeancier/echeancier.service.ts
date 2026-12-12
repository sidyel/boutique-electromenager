import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { firstValueFrom } from 'rxjs';

import { EtatEcheancier, PropositionsEcheancier } from './modeles-echeancier';

/** Paiement en plusieurs fois : offres du tunnel, échéancier d'une commande, reçus. Jamais de montant calculé ici. */
@Injectable({ providedIn: 'root' })
export class EcheancierService {
  private readonly http = inject(HttpClient);

  proposer(zoneId: number | null): Promise<PropositionsEcheancier> {
    const url = zoneId === null ? '/api/commandes/echeanciers' : `/api/commandes/echeanciers?zoneId=${zoneId}`;
    return firstValueFrom(this.http.get<PropositionsEcheancier>(url));
  }

  /** Depuis le lien de suivi de la commande. */
  parSuivi(jeton: string): Promise<EtatEcheancier> {
    return firstValueFrom(this.http.get<EtatEcheancier>(`/api/commandes/suivi/${encodeURIComponent(jeton)}/echeancier`));
  }

  /** Depuis le lien « mes versements » des e-mails. */
  parLien(jeton: string): Promise<EtatEcheancier> {
    return firstValueFrom(this.http.get<EtatEcheancier>(`/api/echeancier/${encodeURIComponent(jeton)}`));
  }

  parCompte(numero: string): Promise<EtatEcheancier> {
    return firstValueFrom(this.http.get<EtatEcheancier>(`/api/compte/commandes/${encodeURIComponent(numero)}/echeancier`));
  }

  /** Page de paiement du prochain versement (lien des e-mails). */
  async payerParLien(jeton: string): Promise<string> {
    const r = await firstValueFrom(
      this.http.post<{ urlPaiement: string }>(`/api/echeancier/${encodeURIComponent(jeton)}/paiement`, {}),
    );
    return r.urlPaiement;
  }

  urlRecuLien(jeton: string, recu: string): string {
    return `/api/echeancier/${encodeURIComponent(jeton)}/recus/${encodeURIComponent(recu)}`;
  }

  urlRecuSuivi(jeton: string, recu: string): string {
    return `/api/commandes/suivi/${encodeURIComponent(jeton)}/recus/${encodeURIComponent(recu)}`;
  }

  urlRecuCompte(numero: string, recu: string): string {
    return `/api/compte/commandes/${encodeURIComponent(numero)}/recus/${encodeURIComponent(recu)}`;
  }
}
