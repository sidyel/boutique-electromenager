import { DatePipe } from '@angular/common';
import { HttpClient } from '@angular/common/http';
import { ChangeDetectionStrategy, ChangeDetectorRef, Component, effect, inject, input, signal, untracked } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import { firstValueFrom } from 'rxjs';

import { ZoneLivraison } from '../../noyau/api/modeles';
import { lireErreur } from '../../noyau/auth/erreurs-api';
import { LIBELLES_STATUT_DEVIS } from '../../noyau/devis/modeles-devis';
import { Bouton } from '../../partage/composants/bouton/bouton';
import { PrixFcfaPipe } from '../../partage/pipes/prix-fcfa.pipe';
import { ApiAdminService } from '../noyau/api-admin.service';
import {
  ChoixLigne,
  Demande,
  FormulaireDevis,
  LigneEditee,
  VueDevis,
  corpsDevis,
  formulaireDepuisDemande,
  formulaireDepuisDevis,
  formulaireVide,
  totalLignes,
} from './modeles-admin-devis';

const URL = '/api/admin/devis';

/** Saisie d'un devis : client, lignes du catalogue ou libres, conditions ; envoi, versions, duplication et PDF. */
@Component({
  selector: 'bi-editeur-devis',
  imports: [FormsModule, DatePipe, RouterLink, Bouton, PrixFcfaPipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrls: ['../admin.scss', './devis.scss'],
  templateUrl: './editeur-devis.html',
})
export class EditeurDevis {
  /** Absent : nouveau devis. */
  readonly id = input<string>();
  /** Demande dont reprendre le client et le lieu. */
  readonly demande = input<string>();

  private readonly api = inject(ApiAdminService);
  private readonly router = inject(Router);
  private readonly detection = inject(ChangeDetectorRef);

  protected readonly vue = signal<VueDevis | null>(null);
  protected readonly zones = signal<ZoneLivraison[]>([]);
  protected readonly recherche = signal('');
  protected readonly choix = signal<ChoixLigne[]>([]);
  protected readonly erreur = signal<string | null>(null);
  protected readonly info = signal<string | null>(null);
  protected readonly envoi = signal(false);
  protected f: FormulaireDevis = formulaireVide();

  protected readonly statuts = LIBELLES_STATUT_DEVIS;
  protected readonly total = () => totalLignes(this.f);

  constructor() {
    firstValueFrom(inject(HttpClient).get<ZoneLivraison[]>('/api/livraison/zones')).then(
      (z) => this.zones.set(z),
      () => undefined,
    );
    // La route change sans recréer l'écran (nouvelle version, duplication)
    effect(() => {
      const id = this.id();
      const demande = this.demande();
      untracked(() => void this.charger(id, demande));
    });
  }

  /** Un devis accepté ne bouge plus ; une version remplacée non plus. */
  protected figee(): boolean {
    const v = this.vue();
    return !!v && (v.statut === 'ACCEPTE' || v.remplace);
  }

  protected async chercher(terme: string): Promise<void> {
    this.recherche.set(terme);
    if (terme.trim().length < 2) {
      this.choix.set([]);
      return;
    }
    try {
      const resultats = await this.api.get<ChoixLigne[]>(`${URL}/choix`, { q: terme.trim() });
      if (terme === this.recherche()) this.choix.set(resultats);
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    }
  }

  protected ajouter(c: ChoixLigne): void {
    this.f.lignes = [...this.f.lignes, {
      type: c.type,
      varianteId: c.type === 'PRODUIT' ? c.id : null,
      prestationId: c.type === 'PRESTATION' ? c.id : null,
      supplementId: c.type === 'SUPPLEMENT' ? c.id : null,
      designation: c.nom,
      prixUnitaire: c.prix,
      quantite: 1,
    }];
    this.recherche.set('');
    this.choix.set([]);
  }

  protected ajouterLibre(type: 'LIBRE' | 'FRAIS'): void {
    this.f.lignes = [...this.f.lignes, {
      type,
      varianteId: null,
      prestationId: null,
      supplementId: null,
      designation: '',
      prixUnitaire: 0,
      quantite: 1,
    }];
  }

  protected retirer(ligne: LigneEditee): void {
    this.f.lignes = this.f.lignes.filter((l) => l !== ligne);
  }

  protected async enregistrer(): Promise<void> {
    const courant = this.vue();
    await this.executer(
      () => courant
        ? this.api.put<VueDevis>(`${URL}/${courant.id}`, corpsDevis(this.f))
        : this.api.post<VueDevis>(URL, corpsDevis(this.f)),
      courant?.statut && courant.statut !== 'BROUILLON' ? 'Nouvelle version créée : envoyez-la au client.' : 'Devis enregistré.',
    );
  }

  protected envoyer(): Promise<void> {
    return this.executer(() => this.api.post<VueDevis>(`${URL}/${this.vue()!.id}/envoi`), 'Devis envoyé.');
  }

  protected dupliquer(): Promise<void> {
    return this.executer(() => this.api.post<VueDevis>(`${URL}/${this.vue()!.id}/duplication`), 'Copie créée en brouillon.');
  }

  protected async telecharger(): Promise<void> {
    const v = this.vue()!;
    try {
      await this.api.telecharger(`${URL}/${v.id}/pdf`, undefined, `${v.numero}.pdf`);
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    }
  }

  private async executer(action: () => Promise<VueDevis>, message: string): Promise<void> {
    if (this.envoi()) return;
    this.envoi.set(true);
    this.erreur.set(null);
    this.info.set(null);
    try {
      const v = await action();
      this.recevoir(v);
      if (String(v.id) !== this.id()) await this.router.navigate(['/admin/devis', v.id], { replaceUrl: true });
      this.info.set(message);
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    } finally {
      this.envoi.set(false);
    }
  }

  private recevoir(v: VueDevis): void {
    this.vue.set(v);
    this.f = formulaireDepuisDevis(v);
    this.detection.markForCheck();
  }

  private async charger(id: string | undefined, demande: string | undefined): Promise<void> {
    // Déjà à l'écran : on vient de l'enregistrer
    if (id && String(this.vue()?.id) === id) return;
    this.erreur.set(null);
    try {
      if (id) {
        this.recevoir(await this.api.get<VueDevis>(`${URL}/${id}`));
        return;
      }
      this.vue.set(null);
      this.f = demande
        ? formulaireDepuisDemande((await this.api.get<Demande>(`/api/admin/demandes-devis/${demande}`)).demande)
        : formulaireVide();
      this.detection.markForCheck();
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    }
  }
}
