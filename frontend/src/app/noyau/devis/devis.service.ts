import { HttpClient, HttpHeaders } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { firstValueFrom } from 'rxjs';

import { AttributionCommande } from '../api/modeles';
import { DemandeDevis, DemandeRecue, DevisClient, SignatureEnvoi } from './modeles-devis';

/** Devis côté client : la demande publique avec ses photos, et le devis ouvert par le lien reçu par e-mail. */
@Injectable({ providedIn: 'root' })
export class DevisService {
  private readonly http = inject(HttpClient);

  demander(demande: DemandeDevis): Promise<DemandeRecue> {
    return firstValueFrom(this.http.post<DemandeRecue>('/api/demandes-devis', demande));
  }

  visite(): Promise<{ prix: number; deductible: boolean }> {
    return firstValueFrom(this.http.get<{ prix: number; deductible: boolean }>('/api/demandes-devis/visite'));
  }

  /** Envoi direct et signé au stockage privé, puis confirmation au serveur. */
  async joindrePhoto(recue: DemandeRecue, cle: string, fichier: File): Promise<void> {
    const base = `/api/demandes-devis/${encodeURIComponent(recue.reference)}/photos/${cle}`;
    const entetes = new HttpHeaders({ 'X-Jeton-Photos': recue.jetonPhotos ?? '' });
    const envoi = await firstValueFrom(this.http.post<SignatureEnvoi>(base, {}, { headers: entetes }));
    const formulaire = new FormData();
    for (const [nom, valeur] of Object.entries(envoi.parametres)) formulaire.append(nom, valeur);
    formulaire.append('file', fichier, fichier.name);
    await firstValueFrom(this.http.post(envoi.urlEnvoi, formulaire));
    await firstValueFrom(this.http.post(`${base}/confirmation`, {}, { headers: entetes }));
  }

  lire(jeton: string): Promise<DevisClient> {
    return firstValueFrom(this.http.get<DevisClient>(this.base(jeton)));
  }

  accepter(
    jeton: string,
    corps: { nom: string; accepte: boolean; attribution: AttributionCommande | null },
  ): Promise<DevisClient> {
    return firstValueFrom(this.http.post<DevisClient>(`${this.base(jeton)}/acceptation`, corps));
  }

  refuser(jeton: string, motif: string): Promise<DevisClient> {
    return firstValueFrom(this.http.post<DevisClient>(`${this.base(jeton)}/refus`, { motif }));
  }

  base(jeton: string): string {
    return `/api/mon-devis/${encodeURIComponent(jeton)}`;
  }
}
