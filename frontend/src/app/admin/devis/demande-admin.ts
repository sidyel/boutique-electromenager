import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, OnInit, inject, input, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';

import { lireErreur } from '../../noyau/auth/erreurs-api';
import { LIBELLES_STATUT_DEVIS } from '../../noyau/devis/modeles-devis';
import { Bouton } from '../../partage/composants/bouton/bouton';
import { PrixFcfaPipe } from '../../partage/pipes/prix-fcfa.pipe';
import { ApiAdminService } from '../noyau/api-admin.service';
import { Demande, FicheDemande, LIBELLES_STATUT_DEMANDE, Visite, libelleProjet } from './modeles-admin-devis';

/** Une demande de devis : le projet et ses photos, la visite technique, les devis établis. */
@Component({
  selector: 'bi-demande-admin',
  imports: [FormsModule, DatePipe, RouterLink, Bouton, PrixFcfaPipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrls: ['../admin.scss', './devis.scss'],
  template: `
    <main class="conteneur adm-page page">
      @if (erreur(); as e) { <p class="adm-erreur" role="alert">{{ e }}</p> }
      @if (info(); as i) { <p class="adm-info" role="status">{{ i }}</p> }
      @if (donnees(); as d) {
        <h1 class="adm-titre">Demande {{ d.demande.reference }}</h1>
        <section class="adm-carte adm-formulaire">
          <p><strong>{{ d.demande.nom }}</strong> · <a [href]="'tel:' + d.demande.telephone">{{ d.demande.telephone }}</a>
            @if (d.demande.email) { · {{ d.demande.email }} }</p>
          <p>{{ projet(d.demande.typeProjet) }} · {{ libelles[d.demande.statut] }} · reçue le {{ d.demande.date | date: 'dd/MM/yyyy HH:mm' }}</p>
          @for (ligne of details(d.demande); track ligne) { <p class="meta">{{ ligne }}</p> }
          @if (d.demande.photos.length) {
            <ul class="photos">
              @for (p of d.demande.photos; track p.cle) {
                <li><a [href]="p.url" target="_blank" rel="noopener"><img [src]="p.url" width="96" height="96" alt="Photo du local" /></a></li>
              }
            </ul>
          }
        </section>

        <section class="adm-carte adm-formulaire" aria-labelledby="titre-visite">
          <h2 id="titre-visite">Visite technique</h2>
          @for (v of d.visites; track v.id) {
            <div class="ligne">
              <span class="ligne__tete">
                <span>{{ v.date | date: 'EEEE dd/MM' }}, {{ v.creneau === 'MATIN' ? 'matin' : 'après-midi' }}</span>
                <span>{{ v.statut === 'PREVUE' ? 'Prévue' : v.statut === 'FAITE' ? 'Faite' : 'Annulée' }}</span>
              </span>
              <span class="meta">{{ v.technicien ?? 'Sans technicien' }} ·
                {{ v.prix === 0 ? 'gratuite' : (v.prix | prixFcfa) + (v.regleLe ? ', réglée' : ', à régler') }}</span>
              @if (v.compteRendu) { <span class="meta">{{ v.compteRendu }}</span> }
              @if (v.statut !== 'ANNULEE') {
                <span class="adm-actions">
                  @if (v.prix > 0 && !v.regleLe) {
                    <select class="adm-saisie" [name]="'moyen-' + v.id" aria-label="Moyen de paiement" [(ngModel)]="moyen">
                      <option value="ESPECES">Espèces</option>
                      <option value="WAVE">Wave</option>
                      <option value="ORANGE_MONEY">Orange Money</option>
                      <option value="VIREMENT">Virement</option>
                    </select>
                    <input class="adm-saisie" [name]="'ref-' + v.id" aria-label="Référence" placeholder="Référence" [(ngModel)]="reference" />
                    <button biBouton type="button" variante="contour" (click)="encaisser(v)">Enregistrer le paiement</button>
                  }
                  @if (v.statut === 'PREVUE') {
                    <button biBouton type="button" variante="fantome" (click)="annuler(v)">Annuler la visite</button>
                  }
                </span>
              }
            </div>
          }
          <div class="grille">
            <label class="adm-etiquette">Date<input class="adm-saisie" type="date" name="date" [(ngModel)]="date" /></label>
            <label class="adm-etiquette">Créneau
              <select class="adm-saisie" name="creneau" [(ngModel)]="creneau">
                <option value="MATIN">Matin</option>
                <option value="APRES_MIDI">Après-midi</option>
              </select>
            </label>
            <label class="adm-etiquette">Technicien
              <select class="adm-saisie" name="technicien" [(ngModel)]="technicienId">
                <option [ngValue]="null">À affecter plus tard</option>
                @for (t of techniciens(); track t.id) { <option [ngValue]="t.id">{{ t.nom }}</option> }
              </select>
            </label>
            <label class="case"><input type="checkbox" name="forcer" [(ngModel)]="forcer" /> Forcer un créneau complet ou fermé</label>
          </div>
          <div class="adm-actions"><button biBouton type="button" [disabled]="!date" (click)="planifier()">Planifier la visite</button></div>
        </section>

        <section class="adm-carte adm-formulaire" aria-labelledby="titre-devis-demande">
          <h2 id="titre-devis-demande">Devis</h2>
          <ul class="liste">
            @for (x of d.devis; track x.id) {
              <li><a class="ligne" [routerLink]="['/admin/devis', x.id]">
                <span class="ligne__tete"><span>{{ x.numero }}</span><span>{{ x.total | prixFcfa }}</span></span>
                <span class="meta">{{ statuts[x.statut] }}{{ x.remplace ? ' (remplacé)' : '' }}</span>
              </a></li>
            } @empty {
              <li class="meta">Aucun devis pour cette demande.</li>
            }
          </ul>
          <div class="adm-actions">
            <a biBouton routerLink="/admin/devis/nouveau" [queryParams]="{ demande: d.demande.id }">Créer un devis</a>
            @if (d.demande.statut !== 'CLOSE' && d.demande.statut !== 'ACCEPTEE') {
              <button biBouton type="button" variante="fantome" (click)="clore()">Clore la demande</button>
            }
          </div>
        </section>
      }
    </main>
  `,
})
export class DemandeAdmin implements OnInit {
  readonly id = input.required<string>();
  private readonly api = inject(ApiAdminService);

  protected readonly donnees = signal<Demande | null>(null);
  protected readonly techniciens = signal<{ id: number; nom: string }[]>([]);
  protected readonly erreur = signal<string | null>(null);
  protected readonly info = signal<string | null>(null);

  protected date = '';
  protected creneau = 'MATIN';
  protected technicienId: number | null = null;
  protected forcer = false;
  protected moyen = 'ESPECES';
  protected reference = '';

  protected readonly libelles = LIBELLES_STATUT_DEMANDE;
  protected readonly statuts = LIBELLES_STATUT_DEVIS;
  protected readonly projet = libelleProjet;

  ngOnInit(): void {
    void this.charger();
    this.api.get<{ techniciens: { id: number; nom: string; actif: boolean }[] }>('/api/admin/techniciens').then(
      (e) => this.techniciens.set(e.techniciens.filter((t) => t.actif)),
      () => undefined,
    );
  }

  /** Les renseignements remplis, en phrases courtes. */
  protected details(d: FicheDemande): string[] {
    const metres = [d.longueurCm, d.largeurCm, d.hauteurCm];
    return [
      d.produit ? `Produit : ${d.produit}` : null,
      metres.some((m) => m !== null) ? `Dimensions : ${metres.map((m) => (m === null ? '?' : (m / 100).toLocaleString('fr-FR'))).join(' × ')} m` : null,
      d.volumeM3 === null ? null : `Volume : ${d.volumeM3} m³`,
      d.temperature ? `Température ${d.temperature === 'NEGATIVE' ? 'négative' : 'positive'}${d.temperatureDegres === null ? '' : ` (${d.temperatureDegres} °C)`}` : null,
      d.usage ? `Produits stockés : ${d.usage}` : null,
      `Lieu : ${[d.adresse, d.quartier, d.zone].filter(Boolean).join(', ')}`,
      d.delaiSouhaite ? `Délai : ${d.delaiSouhaite}` : null,
      d.message,
    ].filter((l): l is string => !!l);
  }

  protected planifier(): Promise<void> {
    return this.executer(
      () => this.api.post(`/api/admin/demandes-devis/${this.id()}/visite`, {
        date: this.date,
        creneau: this.creneau,
        technicienId: this.technicienId,
        forcer: this.forcer,
      }),
      'Visite planifiée.',
    );
  }

  protected annuler(v: Visite): Promise<void> {
    return this.executer(() => this.api.supprimer(`/api/admin/visites/${v.id}`), 'Visite annulée.');
  }

  protected encaisser(v: Visite): Promise<void> {
    return this.executer(
      () => this.api.post(`/api/admin/visites/${v.id}/reglement`, { moyen: this.moyen, reference: this.reference || null }),
      'Paiement de la visite enregistré.',
    );
  }

  protected clore(): Promise<void> {
    return this.executer(() => this.api.post(`/api/admin/demandes-devis/${this.id()}/clore`), 'Demande close.');
  }

  private async executer(action: () => Promise<unknown>, message: string): Promise<void> {
    this.erreur.set(null);
    this.info.set(null);
    try {
      await action();
      this.info.set(message);
      await this.charger();
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    }
  }

  private async charger(): Promise<void> {
    try {
      this.donnees.set(await this.api.get<Demande>(`/api/admin/demandes-devis/${this.id()}`));
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    }
  }
}
