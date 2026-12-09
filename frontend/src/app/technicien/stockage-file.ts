import { InjectionToken } from '@angular/core';

import { ActionEnvoyee, Moment } from './modeles-technicien';

interface ElementCommun {
  cle: string;
  technicienId: number;
  rendezVousId: number;
  /** Ordre des gestes : ils partent dans l'ordre où ils ont été faits. */
  ordre: number;
  /** Refus du serveur : l'élément reste visible jusqu'à « Réessayer » ou « Abandonner ». */
  echec?: string;
}

export type ElementFile = ElementCommun &
  ({ genre: 'ACTION'; action: ActionEnvoyee } | { genre: 'PHOTO'; moment: Moment; fichier: Blob; nom: string });

/** Ce qui attend le réseau. Les coordonnées des clients n'y sont jamais écrites. */
export interface StockageFile {
  /** Faux si le téléphone refuse d'enregistrer (navigation privée) : la page ne doit alors pas être fermée. */
  readonly durable: boolean;
  tout(technicienId: number): Promise<ElementFile[]>;
  enregistrer(element: ElementFile): Promise<void>;
  supprimer(cle: string): Promise<void>;
}

export class StockageMemoire implements StockageFile {
  readonly durable: boolean = false;
  private readonly elements = new Map<string, ElementFile>();

  async tout(technicienId: number): Promise<ElementFile[]> {
    return [...this.elements.values()].filter((e) => e.technicienId === technicienId).sort((a, b) => a.ordre - b.ordre);
  }
  async enregistrer(element: ElementFile): Promise<void> {
    this.elements.set(element.cle, element);
  }
  async supprimer(cle: string): Promise<void> {
    this.elements.delete(cle);
  }
}

const BASE = 'em_technicien';
const MAGASIN = 'file';

/** File d'attente dans IndexedDB : elle survit à la fermeture de la page et du navigateur. */
export class StockageIndexedDb implements StockageFile {
  durable = true;
  private base: Promise<IDBDatabase> | null = null;
  private readonly repli = new StockageMemoire();

  async tout(technicienId: number): Promise<ElementFile[]> {
    const elements = await this.executer<ElementFile[]>('readonly', (m) => m.getAll(), () => this.repli.tout(technicienId));
    return elements.filter((e) => e.technicienId === technicienId).sort((a, b) => a.ordre - b.ordre);
  }

  async enregistrer(element: ElementFile): Promise<void> {
    await this.executer('readwrite', (m) => m.put(element), () => this.repli.enregistrer(element));
  }

  async supprimer(cle: string): Promise<void> {
    await this.executer('readwrite', (m) => m.delete(cle), () => this.repli.supprimer(cle));
  }

  private async executer<T>(
    mode: IDBTransactionMode,
    demande: (magasin: IDBObjectStore) => IDBRequest,
    secours: () => Promise<unknown>,
  ): Promise<T> {
    if (!this.durable) return (await secours()) as T;
    let base: IDBDatabase;
    try {
      base = await (this.base ??= this.ouvrir());
    } catch {
      this.durable = false;
      return (await secours()) as T;
    }
    return new Promise<T>((resoudre, rejeter) => {
      const transaction = base.transaction(MAGASIN, mode);
      const requete = demande(transaction.objectStore(MAGASIN));
      transaction.oncomplete = () => resoudre(requete.result as T);
      transaction.onerror = () => rejeter(transaction.error);
      transaction.onabort = () => rejeter(transaction.error);
    });
  }

  private ouvrir(): Promise<IDBDatabase> {
    return new Promise((resoudre, rejeter) => {
      const requete = indexedDB.open(BASE, 1);
      requete.onupgradeneeded = () => requete.result.createObjectStore(MAGASIN, { keyPath: 'cle' });
      requete.onsuccess = () => resoudre(requete.result);
      requete.onerror = () => rejeter(requete.error);
    });
  }
}

export const STOCKAGE_FILE = new InjectionToken<StockageFile>('STOCKAGE_FILE', {
  providedIn: 'root',
  factory: () => new StockageIndexedDb(),
});
