import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { DestroyRef, Injectable, computed, inject, signal } from '@angular/core';
import { firstValueFrom } from 'rxjs';

import { lireErreur } from '../noyau/auth/erreurs-api';
import { ActionEnvoyee, Moment, Tournee, nouvelleCle } from './modeles-technicien';
import { ElementFile, STOCKAGE_FILE } from './stockage-file';

interface PreparationPhoto {
  dejaRecue: boolean;
  envoi: { urlEnvoi: string; parametres: Record<string, string> } | null;
}

const BASE = '/api/technicien/interventions';
const RELANCE_MS = 30_000;

/**
 * La demande n'a pas été jugée (réseau, panne, limite, notre session) : on la garde pour plus tard. Tout le reste,
 * y compris un refus du stockage des photos, s'affiche : rien ne doit attendre en silence sans pouvoir partir.
 */
function aGarder(erreur: unknown): boolean {
  if (!(erreur instanceof HttpErrorResponse)) return false;
  if (erreur.status === 401 || erreur.status === 403) return !!erreur.url?.includes('/api/');
  return erreur.status === 0 || erreur.status >= 500 || erreur.status === 408 || erreur.status === 429;
}

/**
 * Tournée du technicien et file d'attente hors réseau. Chaque geste est d'abord enregistré sur le téléphone, puis
 * envoyé ; sa clé fait qu'un envoi répété n'a jamais de second effet. Les données des clients restent en mémoire.
 */
@Injectable()
export class TourneeService {
  private readonly http = inject(HttpClient);
  private readonly stockage = inject(STOCKAGE_FILE);

  readonly tournee = signal<Tournee | null>(null);
  readonly file = signal<ElementFile[]>([]);
  readonly horsReseau = signal(false);
  readonly erreur = signal<string | null>(null);
  readonly accesCoupe = signal(false);
  readonly enAttente = computed(() => this.file().length);
  readonly durable = signal(true);

  private technicienId = 0;
  private envois: Promise<void> = Promise.resolve();
  private ordre = 0;

  constructor() {
    const detruit = inject(DestroyRef);
    const relancer = () => void this.synchroniser();
    const couper = () => this.horsReseau.set(true);
    window.addEventListener('online', relancer);
    window.addEventListener('offline', couper);
    const minuterie = setInterval(() => {
      if (this.file().some((e) => !e.echec) || this.horsReseau()) relancer();
    }, RELANCE_MS);
    detruit.onDestroy(() => {
      window.removeEventListener('online', relancer);
      window.removeEventListener('offline', couper);
      clearInterval(minuterie);
    });
  }

  async demarrer(technicienId: number): Promise<void> {
    this.technicienId = technicienId;
    await this.relireFile();
    await this.synchroniser();
  }

  /** Envoie ce qui attend, puis relit la tournée. */
  async synchroniser(): Promise<void> {
    await this.envoyer();
    await this.actualiser();
  }

  async actualiser(): Promise<void> {
    try {
      this.tournee.set(await firstValueFrom(this.http.get<Tournee>(BASE)));
      this.horsReseau.set(false);
      this.erreur.set(null);
      this.accesCoupe.set(false);
    } catch (e) {
      this.noterEchecReseau(e);
    }
  }

  async agir(rendezVousId: number, action: Omit<ActionEnvoyee, 'cle' | 'faiteLe'>): Promise<void> {
    const cle = nouvelleCle();
    await this.ajouter({
      cle,
      technicienId: this.technicienId,
      rendezVousId,
      ordre: this.suivant(),
      genre: 'ACTION',
      action: { ...action, cle, faiteLe: new Date().toISOString() },
    });
    await this.synchroniser();
  }

  async ajouterPhoto(rendezVousId: number, moment: Moment, fichier: Blob, nom: string): Promise<void> {
    await this.ajouter({
      cle: nouvelleCle(),
      technicienId: this.technicienId,
      rendezVousId,
      ordre: this.suivant(),
      genre: 'PHOTO',
      moment,
      fichier,
      nom,
    });
    await this.synchroniser();
  }

  async reessayer(cle: string): Promise<void> {
    const element = this.file().find((e) => e.cle === cle);
    if (!element) return;
    await this.stockage.enregistrer({ ...element, echec: undefined });
    await this.relireFile();
    await this.synchroniser();
  }

  async abandonner(cle: string): Promise<void> {
    await this.stockage.supprimer(cle);
    await this.relireFile();
    await this.synchroniser();
  }

  /** Un seul envoi à la fois : les passes se suivent, un geste ajouté pendant l'une part au plus tard à la suivante. */
  envoyer(): Promise<void> {
    this.envois = this.envois.then(() => this.vider()).catch(() => this.erreur.set('Envoi impossible : réessayez.'));
    return this.envois;
  }

  private async vider(): Promise<void> {
    for (;;) {
      const elements = await this.stockage.tout(this.technicienId);
      // Après un refus, la suite de la même intervention attend la décision du technicien
      const bloquees = new Set(elements.filter((e) => e.echec).map((e) => e.rendezVousId));
      const element = elements.find((e) => !e.echec && !bloquees.has(e.rendezVousId));
      if (!element) return;
      try {
        await this.expedier(element);
        await this.stockage.supprimer(element.cle);
        this.horsReseau.set(false);
      } catch (e) {
        if (aGarder(e)) {
          this.noterEchecReseau(e);
          return;
        }
        await this.stockage.enregistrer({ ...element, echec: lireErreur(e).message });
      }
      await this.relireFile();
    }
  }

  private async expedier(element: ElementFile): Promise<void> {
    const base = `${BASE}/${element.rendezVousId}`;
    if (element.genre === 'ACTION') {
      await firstValueFrom(this.http.post(`${base}/actions`, element.action));
      return;
    }
    const preparation = await firstValueFrom(
      this.http.post<PreparationPhoto>(`${base}/photos`, { cle: element.cle, moment: element.moment }),
    );
    if (preparation.dejaRecue || !preparation.envoi) return;
    const formulaire = new FormData();
    for (const [nom, valeur] of Object.entries(preparation.envoi.parametres)) formulaire.append(nom, valeur);
    formulaire.append('file', element.fichier, element.nom);
    await firstValueFrom(this.http.post(preparation.envoi.urlEnvoi, formulaire));
    await firstValueFrom(this.http.post(`${base}/photos/${element.cle}/confirmation`, {}));
  }

  private noterEchecReseau(erreur: unknown): void {
    const lue = lireErreur(erreur);
    if (lue.statut === 0 || lue.statut >= 500) {
      this.horsReseau.set(true);
    } else if (lue.statut === 401 || lue.statut === 403) {
      // Compte désactivé ou session terminée : les coordonnées des clients quittent aussi l'écran
      this.tournee.set(null);
      this.accesCoupe.set(true);
    } else {
      this.erreur.set(lue.message);
    }
  }

  private async ajouter(element: ElementFile): Promise<void> {
    await this.stockage.enregistrer(element);
    await this.relireFile();
  }

  private async relireFile(): Promise<void> {
    this.file.set(await this.stockage.tout(this.technicienId));
    this.durable.set(this.stockage.durable);
  }

  private suivant(): number {
    this.ordre = Math.max(this.ordre + 1, Date.now());
    return this.ordre;
  }
}
