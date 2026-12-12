import { HttpClient, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { firstValueFrom } from 'rxjs';

import { CommandeSavEligible, CouvertureSav, DetailSav, LigneSav, ObjetSav, SignatureEnvoi } from './modeles-sav';

const BASE = '/api/compte/sav';

/** Après-vente du client connecté : garantie avant envoi, photos envoyées en direct au stockage privé, suivi. */
@Injectable({ providedIn: 'root' })
export class SavService {
  private readonly http = inject(HttpClient);

  commandes(): Promise<CommandeSavEligible[]> {
    return firstValueFrom(this.http.get<CommandeSavEligible[]>(`${BASE}/commandes`));
  }

  couverture(commande: string, ligne: number | null, objet: ObjetSav): Promise<CouvertureSav> {
    let params = new HttpParams().set('commande', commande).set('objet', objet);
    if (ligne) params = params.set('ligne', ligne);
    return firstValueFrom(this.http.get<CouvertureSav>(`${BASE}/garantie`, { params }));
  }

  /** Envoi signé direct vers le dossier privé « sav » ; renvoie la clé à joindre à la demande. */
  async envoyerPhoto(fichier: File): Promise<string> {
    const cle = crypto.randomUUID();
    const signature = await firstValueFrom(this.http.post<SignatureEnvoi>(`${BASE}/photos/signature`, { cle }));
    const formulaire = new FormData();
    for (const [nom, valeur] of Object.entries(signature.parametres)) formulaire.append(nom, valeur);
    formulaire.append('file', fichier, fichier.name);
    await firstValueFrom(this.http.post(signature.urlEnvoi, formulaire));
    return cle;
  }

  creer(corps: { commande: string; ligneId: number | null; objet: ObjetSav; description: string; photos: string[] }): Promise<DetailSav> {
    return firstValueFrom(this.http.post<DetailSav>(BASE, corps));
  }

  lister(): Promise<LigneSav[]> {
    return firstValueFrom(this.http.get<LigneSav[]>(BASE));
  }

  lire(id: number): Promise<DetailSav> {
    return firstValueFrom(this.http.get<DetailSav>(`${BASE}/${id}`));
  }
}
