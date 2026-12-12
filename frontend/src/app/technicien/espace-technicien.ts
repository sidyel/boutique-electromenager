import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router } from '@angular/router';

import { reduirePhoto } from '../admin/noyau/reduire-photo';
import { SessionService } from '../noyau/auth/session.service';
import { libelleCreneau, libelleDate } from '../noyau/rendez-vous/modeles-rendez-vous';
import { SeoService } from '../noyau/seo/seo.service';
import { Bouton } from '../partage/composants/bouton/bouton';
import { PrixFcfaPipe } from '../partage/pipes/prix-fcfa.pipe';
import { FinIntervention, FinSaisie } from './fin-intervention';
import {
  Etape,
  Intervention,
  LIBELLES_ACTION,
  LIBELLES_ETAPE,
  Moment,
  etapeAffichee,
} from './modeles-technicien';
import { ElementFile } from './stockage-file';
import { TourneeService } from './tournee.service';
import { VisitesTechnicien } from './visites-technicien';

/**
 * Espace du technicien. La liste et la fiche sont dans le même écran chargé d'un seul bloc : une fois la page ouverte,
 * tout fonctionne sans réseau (pas de service worker).
 */
@Component({
  selector: 'bi-espace-technicien',
  imports: [FormsModule, Bouton, PrixFcfaPipe, FinIntervention, VisitesTechnicien],
  providers: [TourneeService],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: './technicien.scss',
  template: `
    <main class="tec">
      @if (service.horsReseau()) {
        <div class="tec-bandeau tec-bandeau--alerte" role="status">
          <p><strong>Hors réseau.</strong> Continuez : vos actions seront envoyées au retour du réseau. Ne fermez pas cette page.</p>
        </div>
      }
      @if (service.enAttente(); as n) {
        <div class="tec-bandeau" role="status" data-test="en-attente">
          <p><strong>{{ n }} {{ n > 1 ? 'actions' : 'action' }} en attente d'envoi</strong></p>
          @if (!service.durable()) { <p>Ce téléphone ne les conserve pas : ne fermez pas la page.</p> }
        </div>
      }
      @for (e of refuses(); track e.cle) {
        <div class="tec-bandeau tec-bandeau--erreur" role="alert">
          <p><strong>{{ libelleElement(e) }} refusé ({{ numeroDe(e) }}) :</strong> {{ e.echec }}</p>
          <div class="tec-actions">
            <button biBouton type="button" variante="contour" (click)="service.reessayer(e.cle)">Réessayer</button>
            <button biBouton type="button" variante="contour" (click)="service.abandonner(e.cle)">Abandonner</button>
          </div>
        </div>
      }
      @if (service.erreur()) { <p class="tec-bandeau tec-bandeau--erreur" role="alert">{{ service.erreur() }}</p> }

      @if (!service.tournee()) {
        <h1 class="tec-titre">Mes interventions</h1>
        @if (service.accesCoupe()) {
          <p class="tec-bandeau tec-bandeau--erreur" role="alert">Votre accès est fermé ou votre session est terminée.
            Les actions en attente restent sur ce téléphone.</p>
          <p><a biBouton href="/admin/connexion">Se reconnecter</a></p>
        } @else if (service.horsReseau()) {
          <p>La liste s'affichera au retour du réseau.</p>
        } @else {
          <p role="status">Chargement…</p>
        }
      } @else if (ouverte(); as i) {
        <button biBouton type="button" variante="fantome" (click)="ouvrir(null)">← Mes interventions</button>
        <h1 class="tec-titre">{{ i.client }}</h1>
        <p class="tec-secondaire">{{ date(i.date) }} · {{ creneau(i) }} · {{ i.numero }}</p>
        @if (etape(i); as e) { <p><span class="tec-etat" data-test="etape">{{ libelles[e] }}</span></p> }

        <div class="tec-actions">
          <a biBouton variante="contour" [href]="'tel:' + i.telephone">Appeler</a>
          <a biBouton variante="contour" [href]="whatsapp(i)" target="_blank" rel="noopener">WhatsApp</a>
          @if (i.adresse) { <a biBouton variante="contour" [href]="itineraire(i)" target="_blank" rel="noopener">Itinéraire</a> }
        </div>
        <p>{{ i.adresse }}<br /><span class="tec-secondaire">{{ i.zone }}</span></p>

        @if (fin()) {
          <bi-fin-intervention [intervention]="i" [catalogue]="service.tournee()!.supplements"
            [marchands]="service.tournee()!.marchands"
            (termine)="terminer(i, $event)" (annule)="fin.set(false)" />
        } @else {
          <h2 class="tec-sous-titre">À installer</h2>
          <ul class="tec-liste">
            @for (a of i.appareils; track $index) {
              <li>{{ a.quantite }} × {{ a.nom }}@if (a.variante && a.variante !== 'Standard') { ({{ a.variante }}) }</li>
            }
          </ul>
          @for (p of i.prestations; track $index) {
            <p><strong>{{ p.quantite }} × {{ p.nom }}</strong>@if (p.inclus) {<br /><span class="tec-secondaire">Inclus : {{ p.inclus }}</span>}</p>
          }
          @if (i.aEncaisser > 0 && etape(i) !== 'TERMINEE') {
            <p class="tec-bandeau">À encaisser sur place : <strong>{{ i.aEncaisser | prixFcfa }}</strong></p>
          }
          @if (i.supplements.length) {
            <h2 class="tec-sous-titre">{{ i.surDevis ? 'Prévus au devis (déjà comptés)' : 'Suppléments facturés' }}</h2>
            <ul class="tec-liste">
              @for (s of i.supplements; track $index) { <li>{{ s.quantite }} × {{ s.nom }} : {{ s.total | prixFcfa }}</li> }
            </ul>
          }

          @for (m of moments; track m.code) {
            <h2 class="tec-sous-titre">Photos {{ m.libelle }}</h2>
            <div class="tec-photos">
              @for (p of photosEnvoyees(i, m.code); track p.cle) {
                <img [src]="p.url" [alt]="'Photo ' + m.libelle" loading="lazy" />
              }
              <label class="tec-ajout">
                Ajouter
                <input class="visuellement-masque" type="file" accept="image/*" (change)="ajouterPhoto(i, m.code, $event)" />
              </label>
            </div>
            @if (photosEnAttente(i, m.code); as n) {
              <p class="tec-secondaire">{{ n }} photo{{ n > 1 ? 's' : '' }} en attente d'envoi</p>
            }
          }

          @if (i.signataire) { <p>Validée par <strong>{{ i.signataire }}</strong>.</p> }
          @if (i.motif && etape(i) === 'IMPOSSIBLE') { <p>Motif : {{ i.motif }}</p> }

          @if (impossible()) {
            <form class="tec-formulaire" (ngSubmit)="renoncer(i)">
              <label class="tec-etiquette">Pourquoi l'intervention ne peut-elle pas se faire ?
                <textarea class="tec-saisie" name="motif" rows="3" maxlength="500" required [(ngModel)]="motif"></textarea>
              </label>
              <div class="tec-actions">
                <button biBouton type="button" variante="contour" (click)="impossible.set(false)">Retour</button>
                <button biBouton type="submit" variante="danger" [disabled]="!motif.trim()">Signaler</button>
              </div>
            </form>
          } @else if (etape(i) !== 'TERMINEE' && etape(i) !== 'IMPOSSIBLE') {
            @if (empechement(i); as raison) {
              <p class="tec-bandeau tec-bandeau--alerte">{{ raison }}</p>
            }
            <p><button biBouton type="button" variante="fantome" (click)="impossible.set(true)">Intervention impossible</button></p>
            <div class="tec-pied">
              <div class="tec-actions">
                @switch (etape(i)) {
                  @case ('SUR_PLACE') {
                    <button biBouton type="button" (click)="fin.set(true)">Terminé</button>
                  }
                  @case ('EN_ROUTE') {
                    <button biBouton type="button" (click)="agir(i, 'ARRIVE')">Arrivé</button>
                  }
                  @default {
                    <button biBouton type="button" [disabled]="!!empechement(i)" (click)="agir(i, 'EN_ROUTE')">En route</button>
                    <button biBouton type="button" variante="contour" [disabled]="aVenir(i)" (click)="agir(i, 'ARRIVE')">Arrivé</button>
                  }
                }
              </div>
            </div>
          }
        }
      } @else {
        <div class="tec-ligne">
          <h1 class="tec-titre">Mes interventions</h1>
          <button biBouton type="button" variante="fantome" (click)="deconnecter()">Se déconnecter</button>
        </div>
        @for (groupe of jours(); track groupe.date) {
          <h2 class="tec-sous-titre">{{ groupe.libelle }}</h2>
          @for (i of groupe.interventions; track i.id) {
            <button type="button" class="tec-carte" (click)="ouvrir(i.id)" data-test="intervention">
              <span class="tec-ligne">
                <strong>{{ creneau(i) }}</strong>
                @if (etape(i); as e) { <span class="tec-etat">{{ libelles[e] }}</span> }
              </span>
              <span>{{ i.client }}</span><br />
              <span class="tec-secondaire">{{ i.zone }} · {{ i.appareils[0]?.nom }}</span>
            </button>
          }
        } @empty {
          <p>Aucune intervention d'hier à dans sept jours.</p>
        }
        <bi-visites-technicien />
        <p><button biBouton type="button" variante="contour" (click)="service.synchroniser()">Actualiser</button></p>
      }
    </main>
  `,
})
export class EspaceTechnicien implements OnInit {
  protected readonly service = inject(TourneeService);
  private readonly session = inject(SessionService);
  private readonly router = inject(Router);
  private readonly route = inject(ActivatedRoute);
  private readonly seo = inject(SeoService);

  protected readonly libelles = LIBELLES_ETAPE;
  protected readonly moments: { code: Moment; libelle: string }[] = [
    { code: 'AVANT', libelle: 'avant' },
    { code: 'APRES', libelle: 'après' },
  ];
  protected readonly fin = signal(false);
  protected readonly impossible = signal(false);
  protected motif = '';

  // La fiche ouverte est dans l'adresse (?i=12) : le bouton « retour » du téléphone revient à la liste
  private readonly parametres = toSignal(this.route.queryParamMap, { initialValue: this.route.snapshot.queryParamMap });
  protected readonly ouverte = computed(() => {
    const id = Number(this.parametres().get('i'));
    return this.service.tournee()?.interventions.find((i) => i.id === id) ?? null;
  });
  protected readonly refuses = computed(() => this.service.file().filter((e) => e.echec));
  protected readonly jours = computed(() => {
    const groupes = new Map<string, Intervention[]>();
    for (const i of this.service.tournee()?.interventions ?? []) {
      groupes.set(i.date, [...(groupes.get(i.date) ?? []), i]);
    }
    return [...groupes].map(([date, interventions]) => ({ date, libelle: this.libelleJour(date), interventions }));
  });

  ngOnInit(): void {
    this.seo.definirPage({ titre: 'Mes interventions', indexable: false });
    const id = this.session.utilisateur()?.id;
    if (id) void this.service.demarrer(id);
  }

  protected ouvrir(id: number | null): void {
    this.fin.set(false);
    this.impossible.set(false);
    this.motif = '';
    void this.router.navigate([], { relativeTo: this.route, queryParams: id ? { i: id } : {} });
  }

  protected date(date: string): string {
    return libelleDate(date);
  }

  protected creneau(i: Intervention): string {
    return libelleCreneau(i.creneau, i.dureeCreneaux);
  }

  protected etape(i: Intervention): Etape | null {
    const enAttente = this.service
      .file()
      .flatMap((e) => (e.genre === 'ACTION' && e.rendezVousId === i.id ? [{ type: e.action.type, echec: e.echec }] : []));
    return etapeAffichee(i.etape, enAttente);
  }

  protected aVenir(i: Intervention): boolean {
    return i.date > this.aujourdhui();
  }

  /** Ce qui empêche de partir, en clair. */
  protected empechement(i: Intervention): string | null {
    if (!i.confirmee) return 'Commande pas encore confirmée : appelez le service client avant de partir.';
    if (this.aVenir(i)) return 'Prévue un autre jour : les boutons seront actifs ce jour-là.';
    return null;
  }

  protected agir(i: Intervention, type: 'EN_ROUTE' | 'ARRIVE'): void {
    void this.service.agir(i.id, { type });
  }

  protected terminer(i: Intervention, saisie: FinSaisie): void {
    this.fin.set(false);
    void this.service.agir(i.id, saisie);
  }

  protected renoncer(i: Intervention): void {
    if (!this.motif.trim()) return;
    void this.service.agir(i.id, { type: 'IMPOSSIBLE', motif: this.motif.trim() });
    this.impossible.set(false);
    this.motif = '';
  }

  protected async ajouterPhoto(i: Intervention, moment: Moment, evenement: Event): Promise<void> {
    const champ = evenement.target as HTMLInputElement;
    const fichier = champ.files?.[0];
    champ.value = '';
    if (!fichier) return;
    const reduite = await reduirePhoto(fichier);
    await this.service.ajouterPhoto(i.id, moment, reduite, reduite.name);
  }

  protected photosEnvoyees(i: Intervention, moment: Moment) {
    return i.photos.filter((p) => p.moment === moment);
  }

  protected photosEnAttente(i: Intervention, moment: Moment): number {
    return this.service.file().filter((e) => e.genre === 'PHOTO' && e.rendezVousId === i.id && e.moment === moment).length;
  }

  protected libelleElement(e: ElementFile): string {
    return e.genre === 'PHOTO' ? 'Photo' : `« ${LIBELLES_ACTION[e.action.type]} »`;
  }

  protected numeroDe(e: ElementFile): string {
    return this.service.tournee()?.interventions.find((i) => i.id === e.rendezVousId)?.numero ?? 'intervention retirée';
  }

  protected whatsapp(i: Intervention): string {
    return `https://wa.me/${i.telephone.replace(/\D/g, '')}`;
  }

  protected itineraire(i: Intervention): string {
    return `https://www.google.com/maps/search/?api=1&query=${encodeURIComponent(`${i.adresse}, Sénégal`)}`;
  }

  protected async deconnecter(): Promise<void> {
    await this.session.deconnecter();
    await this.router.navigateByUrl('/admin/connexion');
  }

  /** Date du jour à Dakar (UTC toute l'année). */
  private aujourdhui(): string {
    return new Date().toISOString().slice(0, 10);
  }

  private libelleJour(date: string): string {
    return date === this.aujourdhui() ? `Aujourd’hui, ${libelleDate(date)}` : libelleDate(date);
  }
}
