import { isPlatformBrowser } from '@angular/common';
import { ChangeDetectionStrategy, Component, OnInit, PLATFORM_ID, computed, inject, signal } from '@angular/core';

import { ActivatedRoute } from '@angular/router';

import { lireErreur } from '../../noyau/auth/erreurs-api';
import { Bouton } from '../../partage/composants/bouton/bouton';
import { ApiAdminService } from '../noyau/api-admin.service';
import { LecteurCodeBarres, lectureCodesDisponible } from './lecteur-code-barres';
import {
  FiltreStock, LIBELLES_MOUVEMENTS, LigneStock, MOTIFS_AJUSTEMENT, ModeStock, MouvementStock, PageMouvements, PageStock,
  ResultatStock,
} from './modeles-stock';

const TAILLE = 30;

/**
 * Stock : réception, inventaire et ajustement, pensés pour le téléphone en entrepôt (360 px). Une carte par variante (pas de
 * tableau), un tiroir en bas d'écran avec de grosses zones tactiles, et la lecture du code-barres par l'appareil photo quand
 * le navigateur sait le faire (le champ de recherche accepte aussi le code saisi à la main). Le stock ne s'écrit jamais
 * directement : chaque action est un mouvement journalisé côté serveur.
 */
@Component({
  selector: 'bi-stock-admin',
  imports: [Bouton, LecteurCodeBarres],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: '../admin.scss',
  styles: `
    .barre { display: flex; flex-direction: column; gap: var(--espace-2); margin-block-end: var(--espace-3); }
    .recherche { display: flex; gap: var(--espace-2); }
    .recherche input { flex: 1; min-width: 0; }
    .filtres { display: flex; gap: var(--espace-2); flex-wrap: wrap; }
    .filtre { min-height: 2.75rem; padding-inline: var(--espace-3); font: inherit; color: inherit; background: var(--couleur-surface); border: 1px solid var(--couleur-bordure-forte, var(--couleur-bordure)); border-radius: var(--rayon-sm); cursor: pointer; }
    .filtre[aria-pressed='true'] { background: var(--couleur-sombre); color: var(--couleur-surface); border-color: var(--couleur-sombre); }
    .liste { list-style: none; margin: 0; padding: 0; display: flex; flex-direction: column; gap: var(--espace-2); }
    .ligne { display: grid; grid-template-columns: 1fr auto; gap: var(--espace-1) var(--espace-3); align-items: center; width: 100%; min-height: 2.75rem; padding: var(--espace-3); text-align: start; font: inherit; color: inherit; background: var(--couleur-surface); border: 1px solid var(--couleur-bordure); border-inline-start: 4px solid var(--couleur-succes); border-radius: var(--rayon-sm); cursor: pointer; }
    .ligne--FAIBLE { border-inline-start-color: var(--couleur-alerte); }
    .ligne--RUPTURE { border-inline-start-color: var(--couleur-promo); }
    .ligne__nom { font-weight: 600; overflow-wrap: anywhere; }
    .ligne__meta { grid-column: 1; color: var(--couleur-texte-secondaire); font-size: var(--taille-sm); overflow-wrap: anywhere; }
    .ligne__stock { grid-row: 1 / span 2; grid-column: 2; text-align: end; font-family: var(--police-mono); font-size: var(--taille-xl); font-weight: 700; line-height: 1; }
    .ligne__stock small { display: block; font-family: inherit; font-size: var(--taille-xs, 0.75rem); font-weight: 400; color: var(--couleur-texte-secondaire); }
    .mono { font-family: var(--police-mono); }
    .fond { position: fixed; inset: 0; z-index: var(--z-modale, 100); background: rgb(0 0 0 / 0.5); }
    .tiroir { position: fixed; inset-inline: 0; bottom: 0; z-index: calc(var(--z-modale, 100) + 1); max-height: 90dvh; overflow: auto; padding: var(--espace-4); padding-bottom: calc(var(--espace-4) + env(safe-area-inset-bottom, 0px)); background: var(--couleur-surface); border-top: 1px solid var(--couleur-bordure); display: flex; flex-direction: column; gap: var(--espace-3); }
    @media (min-width: 48rem) { .tiroir { inset-inline: auto; inset-inline-end: var(--espace-4); bottom: var(--espace-4); width: 26rem; border: 1px solid var(--couleur-bordure); border-radius: var(--rayon-md); } }
    .tiroir__tete { display: flex; justify-content: space-between; gap: var(--espace-2); align-items: flex-start; }
    .tiroir__tete h2 { margin: 0; font-size: var(--taille-lg); overflow-wrap: anywhere; }
    .chiffres { display: grid; grid-template-columns: repeat(3, 1fr); gap: var(--espace-2); margin: 0; }
    .chiffres div { padding: var(--espace-2); background: var(--couleur-fond); border-radius: var(--rayon-sm); text-align: center; }
    .chiffres dt { font-size: var(--taille-xs, 0.75rem); color: var(--couleur-texte-secondaire); }
    .chiffres dd { margin: 0; font-family: var(--police-mono); font-size: var(--taille-lg); font-weight: 700; }
    .modes { display: grid; grid-template-columns: repeat(3, 1fr); gap: var(--espace-1); }
    .mode { min-height: 2.75rem; font: inherit; color: inherit; background: var(--couleur-fond); border: 1px solid var(--couleur-bordure); border-radius: var(--rayon-sm); cursor: pointer; }
    .mode[aria-pressed='true'] { background: var(--couleur-accent); border-color: var(--couleur-accent); color: var(--couleur-surface); font-weight: 600; }
    .quantite { display: grid; grid-template-columns: 3.25rem 1fr 3.25rem; gap: var(--espace-2); }
    .quantite button { min-height: 3.25rem; font: inherit; font-size: var(--taille-xl); color: inherit; background: var(--couleur-fond); border: 1px solid var(--couleur-bordure-forte, var(--couleur-bordure)); border-radius: var(--rayon-sm); cursor: pointer; }
    .quantite input { min-width: 0; min-height: 3.25rem; text-align: center; font-family: var(--police-mono); font-size: var(--taille-xl); }
    .sens { display: grid; grid-template-columns: 1fr 1fr; gap: var(--espace-2); }
    .motifs { display: flex; gap: var(--espace-2); flex-wrap: wrap; }
    .motifs button { min-height: 2.75rem; padding-inline: var(--espace-3); font: inherit; color: inherit; background: var(--couleur-fond); border: 1px solid var(--couleur-bordure); border-radius: var(--rayon-sm); cursor: pointer; }
    .ecart { margin: 0; font-family: var(--police-mono); font-weight: 600; }
    .ecart--moins { color: var(--couleur-promo); }
    .ecart--plus { color: var(--couleur-succes); }
    .histo { list-style: none; margin: 0; padding: 0; display: flex; flex-direction: column; gap: var(--espace-1); font-size: var(--taille-sm); }
    .histo li { display: grid; grid-template-columns: auto 1fr auto; gap: var(--espace-2); padding-block: var(--espace-1); border-bottom: 1px solid var(--couleur-bordure); }
    .seuil { display: flex; gap: var(--espace-2); align-items: flex-end; }
    .seuil label { flex: 1; min-width: 0; }
  `,
  template: `
    <main class="conteneur adm-page">
      <h1 class="adm-titre">Stock</h1>

      <div class="barre">
        <form class="recherche" role="search" (submit)="$event.preventDefault(); lancer()">
          <input class="adm-saisie" type="search" name="recherche" inputmode="search" autocomplete="off" enterkeyhint="search"
                 aria-label="Rechercher un produit, un SKU ou un code-barres" placeholder="Produit, SKU ou code-barres"
                 [value]="saisie()" (input)="saisie.set(valeur($event))" />
          @if (scanPossible()) {
            <button biBouton type="button" variante="secondaire" (click)="scannerOuvert.set(true)" aria-label="Scanner un code-barres">Scanner</button>
          }
          <button biBouton type="submit" variante="principal">Chercher</button>
        </form>
        <div class="filtres" role="group" aria-label="Filtrer le stock">
          <button type="button" class="filtre" [attr.aria-pressed]="filtre() === 'tous'" (click)="changerFiltre('tous')">Tous</button>
          <button type="button" class="filtre" [attr.aria-pressed]="filtre() === 'faible'" (click)="changerFiltre('faible')">
            Stock faible ({{ stockFaible() + enRupture() }})</button>
          <button type="button" class="filtre" [attr.aria-pressed]="filtre() === 'rupture'" (click)="changerFiltre('rupture')">
            Ruptures ({{ enRupture() }})</button>
        </div>
      </div>

      <div aria-live="polite">
        @if (erreur(); as e) { <p class="adm-erreur" role="alert">{{ e }}</p> }
        @if (avis(); as a) { <p class="adm-info" role="status">{{ a }}</p> }
      </div>

      @if (chargement() && lignes().length === 0) {
        <p class="adm-info" role="status">Chargement du stock…</p>
      } @else if (lignes().length === 0 && !erreur()) {
        <p class="adm-info" role="status">Aucune variante ne correspond.</p>
      }

      <ul class="liste" aria-label="Variantes">
        @for (l of lignes(); track l.varianteId) {
          <li>
            <button type="button" class="ligne" [class]="'ligne ligne--' + l.etat" (click)="ouvrir(l)">
              <span class="ligne__nom">{{ l.produit }}</span>
              <span class="ligne__meta">{{ l.libelle }} · <span class="mono">{{ l.sku }}</span></span>
              <span class="ligne__stock">{{ l.stock }}<small>{{ etiquette(l) }}</small></span>
            </button>
          </li>
        }
      </ul>

      @if (lignes().length < total()) {
        <div class="adm-actions">
          <button biBouton type="button" variante="secondaire" [chargement]="chargement()" (click)="plus()">
            Voir plus ({{ total() - lignes().length }})
          </button>
        </div>
      }
    </main>

    @if (selection(); as l) {
      <div class="fond" (click)="fermer()" aria-hidden="true"></div>
      <section class="tiroir" role="dialog" aria-modal="true" aria-labelledby="titre-tiroir">
        <div class="tiroir__tete">
          <div>
            <h2 id="titre-tiroir">{{ l.produit }}</h2>
            <span class="mono">{{ l.libelle }} · {{ l.sku }}</span>
          </div>
          <button biBouton type="button" variante="fantome" (click)="fermer()" aria-label="Fermer">Fermer</button>
        </div>

        <dl class="chiffres">
          <div><dt>Vendable</dt><dd>{{ l.stock }}</dd></div>
          <div><dt>Réservé</dt><dd>{{ l.reserve }}</dd></div>
          <div><dt>Sur l'étagère</dt><dd>{{ l.physique }}</dd></div>
        </dl>

        <div class="modes" role="group" aria-label="Opération">
          <button type="button" class="mode" [attr.aria-pressed]="mode() === 'reception'" (click)="choisirMode('reception')">Réception</button>
          <button type="button" class="mode" [attr.aria-pressed]="mode() === 'inventaire'" (click)="choisirMode('inventaire')">Inventaire</button>
          <button type="button" class="mode" [attr.aria-pressed]="mode() === 'ajustement'" (click)="choisirMode('ajustement')">Ajustement</button>
        </div>

        <form class="adm-formulaire" (submit)="$event.preventDefault(); valider()">
          @if (mode() === 'ajustement') {
            <div class="sens" role="group" aria-label="Sens de l'ajustement">
              <button type="button" class="mode" [attr.aria-pressed]="sens() === -1" (click)="sens.set(-1)">Retirer</button>
              <button type="button" class="mode" [attr.aria-pressed]="sens() === 1" (click)="sens.set(1)">Ajouter</button>
            </div>
          }

          <label class="adm-etiquette">
            {{ libelleQuantite() }}
            <span class="quantite">
              <button type="button" aria-label="Moins un" (click)="pas(-1)">−</button>
              <input class="adm-saisie" type="number" name="quantite" inputmode="numeric" min="0" step="1" autocomplete="off"
                     [value]="quantite() ?? ''" (input)="quantite.set(nombre($event))" />
              <button type="button" aria-label="Plus un" (click)="pas(1)">+</button>
            </span>
          </label>

          @if (mode() === 'inventaire') {
            @if (ecart(); as e) {
              <p class="ecart" [class.ecart--moins]="e.valeur < 0" [class.ecart--plus]="e.valeur > 0" aria-live="polite">{{ e.texte }}</p>
            }
          }

          @if (mode() === 'reception') {
            <label class="adm-etiquette">Référence (bon de livraison, facultatif)
              <input class="adm-saisie" type="text" name="reference" maxlength="200" autocomplete="off"
                     [value]="reference()" (input)="reference.set(valeur($event))" />
            </label>
          }

          @if (mode() === 'ajustement') {
            <label class="adm-etiquette">Motif (obligatoire)
              <input class="adm-saisie" type="text" name="motif" maxlength="200" autocomplete="off" required
                     [value]="motif()" (input)="motif.set(valeur($event))" />
            </label>
            <div class="motifs" role="group" aria-label="Motifs courants">
              @for (m of motifsCourants; track m) {
                <button type="button" (click)="motif.set(m)">{{ m }}</button>
              }
            </div>
          }

          @if (erreurAction(); as e) { <p class="adm-erreur" role="alert">{{ e }}</p> }
          @if (confirmation(); as c) { <p class="adm-info" role="status">{{ c }}</p> }

          <button biBouton type="submit" variante="principal" [chargement]="envoi()" [disabled]="!formulaireValide()">
            {{ libelleAction() }}
          </button>
        </form>

        <form class="seuil" (submit)="$event.preventDefault(); enregistrerSeuil()">
          <label class="adm-etiquette">Seuil d'alerte (stock faible)
            <input class="adm-saisie" type="number" name="seuil" inputmode="numeric" min="0" step="1"
                   [value]="seuil() ?? ''" (input)="seuil.set(nombre($event))" />
          </label>
          <button biBouton type="submit" variante="secondaire" [disabled]="seuil() === null || seuil() === l.seuilAlerte">Enregistrer</button>
        </form>

        <div>
          <button biBouton type="button" variante="fantome" (click)="basculerHistorique()">
            {{ historique() ? "Masquer l'historique" : "Voir l'historique" }}
          </button>
          @if (historique(); as h) {
            @if (h.length === 0) { <p class="adm-info">Aucun mouvement.</p> }
            <ul class="histo" aria-label="Derniers mouvements">
              @for (m of h; track m.id) {
                <li>
                  <span class="mono">{{ m.quantite > 0 ? '+' : '' }}{{ m.quantite }}</span>
                  <span>{{ libelleMouvement(m) }}<br /><small>{{ m.auteur }} · {{ m.date.slice(0, 10) }}</small></span>
                  <span class="mono">{{ m.stockApres }}</span>
                </li>
              }
            </ul>
          }
        </div>
      </section>
    }

    @if (scannerOuvert()) {
      @defer {
        <bi-lecteur-code-barres (code)="codeLu($event)" (ferme)="scannerOuvert.set(false)" />
      }
    }
  `,
})
export class StockAdmin implements OnInit {
  private readonly api = inject(ApiAdminService);
  private readonly navigateur = isPlatformBrowser(inject(PLATFORM_ID));
  private readonly route = inject(ActivatedRoute);

  protected readonly motifsCourants = MOTIFS_AJUSTEMENT;

  protected readonly lignes = signal<LigneStock[]>([]);
  protected readonly total = signal(0);
  protected readonly enRupture = signal(0);
  protected readonly stockFaible = signal(0);
  protected readonly filtre = signal<FiltreStock>('tous');
  protected readonly saisie = signal('');
  protected readonly chargement = signal(false);
  protected readonly erreur = signal<string | null>(null);
  protected readonly avis = signal<string | null>(null);
  private page = 0;
  private recherche = '';
  /** Numéro de la dernière demande de liste : une réponse tardive d'une ancienne recherche est ignorée. */
  private demande = 0;

  protected readonly scannerOuvert = signal(false);
  protected readonly scanPossible = computed(() => this.navigateur && lectureCodesDisponible());

  protected readonly selection = signal<LigneStock | null>(null);
  protected readonly mode = signal<ModeStock>('reception');
  protected readonly sens = signal<1 | -1>(-1);
  protected readonly quantite = signal<number | null>(null);
  protected readonly reference = signal('');
  protected readonly motif = signal('');
  protected readonly seuil = signal<number | null>(null);
  protected readonly envoi = signal(false);
  protected readonly erreurAction = signal<string | null>(null);
  protected readonly confirmation = signal<string | null>(null);
  protected readonly historique = signal<MouvementStock[] | null>(null);

  /** Écart que l'inventaire va enregistrer, calculé comme le fait le serveur : compté − (vendable + réservé). */
  protected readonly ecart = computed(() => {
    const l = this.selection();
    const q = this.quantite();
    if (!l || q === null) return null;
    if (q < l.reserve) {
      return { valeur: 0, texte: `Moins que les ${l.reserve} article(s) déjà réservés : recomptez.` };
    }
    const valeur = q - l.physique;
    return { valeur, texte: valeur === 0 ? 'Aucun écart : le stock est juste.' : `Écart : ${valeur > 0 ? '+' : ''}${valeur}` };
  });

  protected readonly formulaireValide = computed(() => {
    const q = this.quantite();
    if (q === null || !Number.isInteger(q) || this.envoi()) return false;
    switch (this.mode()) {
      case 'reception': return q >= 1;
      case 'inventaire': return q >= 0 && (this.selection()?.reserve ?? 0) <= q;
      case 'ajustement': return q >= 1 && this.motif().trim().length >= 3;
    }
  });

  ngOnInit(): void {
    // Lien du tableau de bord : /admin/stock?filtre=rupture ou ?filtre=faible
    const demande = this.route.snapshot.queryParamMap.get('filtre');
    if (demande === 'faible' || demande === 'rupture') {
      this.filtre.set(demande);
    }
    void this.charger(true);
  }

  protected valeur(evenement: Event): string {
    return (evenement.target as HTMLInputElement).value;
  }

  protected nombre(evenement: Event): number | null {
    const texte = (evenement.target as HTMLInputElement).value.trim();
    return texte === '' ? null : Number(texte);
  }

  protected etiquette(l: LigneStock): string {
    return l.etat === 'RUPTURE' ? 'rupture' : l.etat === 'FAIBLE' ? 'faible' : 'en stock';
  }

  protected libelleMouvement(m: MouvementStock): string {
    return LIBELLES_MOUVEMENTS[m.type] + (m.commande ? ` ${m.commande}` : '') + (m.motif && m.type === 'AJUSTEMENT' ? ` — ${m.motif.replace('Ajustement : ', '')}` : '');
  }

  protected libelleQuantite(): string {
    switch (this.mode()) {
      case 'reception': return 'Quantité reçue';
      case 'inventaire': return 'Quantité comptée sur l’étagère';
      case 'ajustement': return this.sens() === 1 ? 'Quantité à ajouter' : 'Quantité à retirer';
    }
  }

  protected libelleAction(): string {
    switch (this.mode()) {
      case 'reception': return 'Enregistrer la réception';
      case 'inventaire': return 'Enregistrer le comptage';
      case 'ajustement': return "Enregistrer l'ajustement";
    }
  }

  // ------------------------------------------------------------------------------------------ liste

  protected lancer(): void {
    this.recherche = this.saisie().trim();
    void this.charger(true);
  }

  protected changerFiltre(f: FiltreStock): void {
    this.filtre.set(f);
    void this.charger(true);
  }

  protected plus(): void {
    void this.charger(false);
  }

  private async charger(depart: boolean): Promise<void> {
    if (depart) this.page = 0;
    else this.page += 1;
    const numero = ++this.demande;
    this.chargement.set(true);
    this.erreur.set(null);
    const params: Record<string, string> = { filtre: this.filtre(), page: String(this.page), taille: String(TAILLE) };
    if (this.recherche) params['q'] = this.recherche;
    try {
      const reponse = await this.api.get<PageStock>('/api/admin/stock', params);
      if (numero !== this.demande) return;
      this.lignes.set(depart ? reponse.lignes : [...this.lignes(), ...reponse.lignes]);
      this.total.set(reponse.total);
      this.enRupture.set(reponse.enRupture);
      this.stockFaible.set(reponse.stockFaible);
    } catch (e) {
      if (numero === this.demande) this.erreur.set(lireErreur(e).message);
    } finally {
      if (numero === this.demande) this.chargement.set(false);
    }
  }

  // ------------------------------------------------------------------------------------------ code-barres

  /** Code lu par la caméra : la recherche s'en charge ; une seule variante trouvée ouvre directement le tiroir. */
  protected async codeLu(code: string): Promise<void> {
    this.scannerOuvert.set(false);
    this.saisie.set(code);
    this.recherche = code;
    this.avis.set(null);
    await this.charger(true);
    const trouvees = this.lignes();
    if (trouvees.length === 1) this.ouvrir(trouvees[0]);
    else if (trouvees.length === 0 && !this.erreur()) this.avis.set(`Aucune variante pour le code ${code}.`);
  }

  // ------------------------------------------------------------------------------------------ tiroir

  protected ouvrir(l: LigneStock): void {
    this.selection.set(l);
    this.mode.set('reception');
    this.sens.set(-1);
    this.quantite.set(null);
    this.reference.set('');
    this.motif.set('');
    this.seuil.set(l.seuilAlerte);
    this.erreurAction.set(null);
    this.confirmation.set(null);
    this.historique.set(null);
  }

  protected fermer(): void {
    this.selection.set(null);
  }

  protected choisirMode(m: ModeStock): void {
    this.mode.set(m);
    this.quantite.set(null);
    this.erreurAction.set(null);
    this.confirmation.set(null);
  }

  protected pas(delta: number): void {
    const courant = this.quantite() ?? (this.mode() === 'inventaire' ? (this.selection()?.physique ?? 0) : 0);
    this.quantite.set(Math.max(0, courant + delta));
  }

  protected async valider(): Promise<void> {
    const l = this.selection();
    const q = this.quantite();
    if (!l || q === null || !this.formulaireValide()) return;
    this.envoi.set(true);
    this.erreurAction.set(null);
    this.confirmation.set(null);
    const base = `/api/admin/stock/${l.varianteId}`;
    try {
      let reponse: ResultatStock;
      switch (this.mode()) {
        case 'reception':
          reponse = await this.api.post<ResultatStock>(`${base}/reception`, { quantite: q, reference: this.reference().trim() || null });
          break;
        case 'inventaire':
          reponse = await this.api.post<ResultatStock>(`${base}/inventaire`, { quantiteComptee: q });
          break;
        case 'ajustement':
          reponse = await this.api.post<ResultatStock>(`${base}/ajustement`, { variation: this.sens() * q, motif: this.motif().trim() });
          break;
      }
      this.appliquer(reponse.ligne);
      this.confirmation.set(reponse.message);
      this.quantite.set(null);
      this.motif.set('');
      this.reference.set('');
      if (this.historique()) void this.chargerHistorique(l.varianteId);
      void this.rafraichirCompteurs();
    } catch (e) {
      const lue = lireErreur(e);
      this.erreurAction.set(lue.message);
      // Le stock a bougé entre-temps (vente, autre personne) : on remet les chiffres à jour
      if (lue.statut === 409) void this.actualiser(l.varianteId);
    } finally {
      this.envoi.set(false);
    }
  }

  protected async enregistrerSeuil(): Promise<void> {
    const l = this.selection();
    const s = this.seuil();
    if (!l || s === null || !Number.isInteger(s) || s < 0) return;
    this.erreurAction.set(null);
    try {
      const ligne = await this.api.put<LigneStock>(`/api/admin/stock/${l.varianteId}/seuil`, { seuilAlerte: s });
      this.appliquer(ligne);
      this.confirmation.set('Seuil enregistré.');
      void this.rafraichirCompteurs();
    } catch (e) {
      this.erreurAction.set(lireErreur(e).message);
    }
  }

  protected async basculerHistorique(): Promise<void> {
    const l = this.selection();
    if (!l) return;
    if (this.historique()) {
      this.historique.set(null);
      return;
    }
    await this.chargerHistorique(l.varianteId);
  }

  private async chargerHistorique(varianteId: number): Promise<void> {
    try {
      const page = await this.api.get<PageMouvements>(`/api/admin/stock/${varianteId}/mouvements`, { taille: '10' });
      if (this.selection()?.varianteId === varianteId) this.historique.set(page.mouvements);
    } catch (e) {
      this.erreurAction.set(lireErreur(e).message);
    }
  }

  private async actualiser(varianteId: number): Promise<void> {
    try {
      this.appliquer(await this.api.get<LigneStock>(`/api/admin/stock/${varianteId}`));
    } catch {
      // La ligne reste telle quelle ; l'erreur déjà affichée suffit
    }
  }

  /** Remplace la ligne dans la liste et dans le tiroir. */
  private appliquer(ligne: LigneStock): void {
    this.lignes.update((liste) => liste.map((x) => (x.varianteId === ligne.varianteId ? ligne : x)));
    if (this.selection()?.varianteId === ligne.varianteId) {
      this.selection.set(ligne);
      this.seuil.set(ligne.seuilAlerte);
    }
  }

  private async rafraichirCompteurs(): Promise<void> {
    try {
      const page = await this.api.get<PageStock>('/api/admin/stock', { filtre: 'rupture', taille: '1' });
      this.enRupture.set(page.enRupture);
      this.stockFaible.set(page.stockFaible);
    } catch {
      // Les compteurs se corrigeront au prochain chargement
    }
  }
}
