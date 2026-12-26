import { HttpClient, HttpErrorResponse, HttpHeaders } from '@angular/common/http';
import { Injectable, inject, signal } from '@angular/core';
import { firstValueFrom } from 'rxjs';

/** Réponse de `GET /api/admin/moi`. */
export interface Moi {
  id: number;
  email: string;
  prenom: string;
  nom: string;
  role: RoleEquipe;
  secondFacteurActif: boolean;
  codesSecoursRestants: number;
  avertissements: { code: string; message: string }[];
  /** Faux seulement pendant des essais en local (boutique.second-facteur.actif=false) : bandeau permanent. */
  controlesConnexionActifs: boolean;
}

export type RoleEquipe = 'SERVICE_CLIENT' | 'GESTIONNAIRE_STOCK' | 'ADMIN' | 'SUPER_ADMIN' | 'TECHNICIEN';

export const LIBELLES_ROLES: Record<RoleEquipe, string> = {
  SERVICE_CLIENT: 'Service client',
  GESTIONNAIRE_STOCK: 'Gestionnaire de stock',
  ADMIN: 'Administrateur',
  SUPER_ADMIN: 'Super-administrateur',
  TECHNICIEN: 'Technicien',
};

/**
 * Appels à l'API d'administration. Une action sensible refusée avec `REAUTHENTIFICATION_REQUISE` ouvre la fenêtre de saisie
 * du code TOTP (ADR 0009 §8), puis la requête est rejouée une seule fois.
 */
@Injectable({ providedIn: 'root' })
export class ApiAdminService {
  private readonly http = inject(HttpClient);

  /** Vrai pendant que la fenêtre de code est ouverte. */
  readonly reauthentificationOuverte = signal(false);
  private attente: { resoudre: (ok: boolean) => void } | null = null;

  async appeler<T>(requete: () => Promise<T>): Promise<T> {
    try {
      return await requete();
    } catch (e) {
      if (!(e instanceof HttpErrorResponse) || e.status !== 403 || (e.error as { code?: string } | null)?.code !== 'REAUTHENTIFICATION_REQUISE') {
        throw e;
      }
      if (!(await this.demanderCode())) throw e;
      return requete();
    }
  }

  get<T>(url: string, params?: Record<string, string>): Promise<T> {
    return firstValueFrom(this.http.get<T>(url, { params }));
  }
  /**
   * Lecture conditionnelle (ETag) : `corps` vaut `null` quand le serveur répond 304, c'est-à-dire rien de changé.
   * Sert à l'actualisation périodique de la file des commandes sans retransférer la liste.
   */
  async lireSiModifie<T>(url: string, etag: string | null): Promise<{ corps: T | null; etag: string | null }> {
    const entetes = etag ? new HttpHeaders({ 'If-None-Match': etag }) : undefined;
    const reponse = await firstValueFrom(this.http.get<T>(url, { headers: entetes, observe: 'response' }));
    if (reponse.status === 304) return { corps: null, etag };
    return { corps: reponse.body, etag: reponse.headers.get('ETag') };
  }
  post<T>(url: string, corps: unknown = {}): Promise<T> {
    return this.appeler(() => firstValueFrom(this.http.post<T>(url, corps)));
  }
  put<T>(url: string, corps: unknown): Promise<T> {
    return this.appeler(() => firstValueFrom(this.http.put<T>(url, corps)));
  }
  patch<T>(url: string, corps: unknown): Promise<T> {
    return this.appeler(() => firstValueFrom(this.http.patch<T>(url, corps)));
  }
  /** Suppression (code TOTP demandé si la route l'exige). */
  supprimer<T = void>(url: string): Promise<T> {
    return this.appeler(() => firstValueFrom(this.http.delete<T>(url)));
  }

  /**
   * Télécharge un fichier (PDF, CSV) avec le jeton d'accès, puis le propose à l'enregistrement. Une route qui exige un code
   * TOTP ouvre la fenêtre de réauthentification, comme les autres appels. Navigateur uniquement.
   */
  async telecharger(url: string, params: Record<string, string> | undefined, nomParDefaut: string): Promise<void> {
    const lire = () =>
      firstValueFrom(this.http.get(url, { params, responseType: 'blob', observe: 'response' })).catch(async (e: unknown) => {
        // Une erreur d'un téléchargement arrive en Blob : on la relit en JSON pour reconnaître REAUTHENTIFICATION_REQUISE
        if (e instanceof HttpErrorResponse && e.error instanceof Blob) {
          let corps: unknown = null;
          try {
            corps = JSON.parse(await e.error.text());
          } catch {
            // corps non JSON : l'erreur garde alors un corps vide
          }
          throw new HttpErrorResponse({ error: corps, status: e.status, statusText: e.statusText, url: e.url ?? undefined, headers: e.headers });
        }
        throw e;
      });
    const reponse = await this.appeler(lire);
    const disposition = reponse.headers.get('Content-Disposition') ?? '';
    const nom = /filename="?([^";]+)"?/.exec(disposition)?.[1] ?? nomParDefaut;
    const adresse = URL.createObjectURL(reponse.body as Blob);
    const lien = document.createElement('a');
    lien.href = adresse;
    lien.download = nom;
    lien.click();
    setTimeout(() => URL.revokeObjectURL(adresse), 10_000);
  }

  /** Ouvre la fenêtre de réauthentification ; `true` si un code juste a été saisi. */
  demanderCode(): Promise<boolean> {
    this.reauthentificationOuverte.set(true);
    return new Promise<boolean>((resoudre) => (this.attente = { resoudre }));
  }

  async validerCode(code: string): Promise<void> {
    await firstValueFrom(this.http.post('/api/admin/reauthentification', { code }));
    this.fermer(true);
  }

  annulerCode(): void {
    this.fermer(false);
  }

  private fermer(ok: boolean): void {
    this.reauthentificationOuverte.set(false);
    this.attente?.resoudre(ok);
    this.attente = null;
  }
}
