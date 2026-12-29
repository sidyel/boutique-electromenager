import { HttpClient } from '@angular/common/http';
import { DOCUMENT } from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  afterNextRender,
  computed,
  effect,
  inject,
  signal,
} from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import { firstValueFrom } from 'rxjs';

import {
  CreationCommande,
  ModePaiement,
  OptionsCommande,
  ZoneLivraison,
} from '../../../noyau/api/modeles';
import { AttributionService } from '../../../noyau/attribution/attribution.service';
import { CommandeService, ErreurCommande } from '../../../noyau/commande/commande.service';
import { EcheancierService } from '../../../noyau/echeancier/echeancier.service';
import {
  OffreEcheancier,
  PropositionsEcheancier,
  estFractionne,
  libelleEcheance,
  titreOffre,
} from '../../../noyau/echeancier/modeles-echeancier';
import { ecrireSession, effacerSession, lireSession } from '../../../noyau/donnees/stockage-session';
import { articlesSuivis } from '../../../noyau/panier/articles-suivis';
import { panierVide } from '../../../noyau/panier/articles-suivis';
import { PanierService } from '../../../noyau/panier/panier.service';
import { ChoixCreneau, CreneauxPanier, libelleRendezVous } from '../../../noyau/rendez-vous/modeles-rendez-vous';
import { RendezVousService } from '../../../noyau/rendez-vous/rendez-vous.service';
import { SeoService } from '../../../noyau/seo/seo.service';
import { SuiviService } from '../../../noyau/suivi/suivi.service';
import { normaliserTelephone } from '../../../noyau/telephone-senegal';
import { Bouton } from '../../../partage/composants/bouton/bouton';
import { Champ } from '../../../partage/composants/champ/champ';
import { Icone } from '../../../partage/composants/icone/icone';
import { Squelette } from '../../../partage/composants/squelette/squelette';
import { SelecteurCreneau } from '../../../partage/composants/selecteur-creneau/selecteur-creneau';
import { PrixFcfaPipe } from '../../../partage/pipes/prix-fcfa.pipe';
import {
  BrouillonCommande,
  CLE_BROUILLON,
  Erreurs,
  aDesErreurs,
  brouillonVide,
  erreursCoordonnees,
  erreursLivraison,
  erreursPaiement,
  lireBrouillon,
  montantsCommande,
  blocageInstallation,
  comprendInstallation,
} from '../brouillon-commande';

const ETAPES = ['Coordonnées', 'Livraison', 'Paiement', 'Récapitulatif'] as const;

/**
 * Tunnel de commande (`/commande`, noindex) : une seule page, quatre étapes repliables, invité possible.
 *
 * - Téléphone obligatoire (+221), e-mail facultatif mais recommandé.
 * - Un bouton d'action principale, toujours à portée du pouce (barre fixe en bas sur mobile).
 * - Les saisies sont gardées dans sessionStorage (rechargement, retour arrière) et effacées après la commande.
 * - « Commander » est désactivé pendant l'envoi ; la clé d'idempotence (CommandeService) rend un nouvel essai sans
 *   risque après une coupure réseau.
 * - Les montants affichés sont ceux du panier du serveur ; le total est renvoyé avec la commande et refusé s'il a
 *   changé entre-temps.
 */
@Component({
  selector: 'bi-page-commande',
  imports: [Bouton, Champ, FormsModule, Icone, PrixFcfaPipe, RouterLink, SelecteurCreneau, Squelette],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './page-commande.html',
  styleUrl: './page-commande.scss',
})
export class PageCommande {
  protected readonly panier = inject(PanierService);
  private readonly commandes = inject(CommandeService);
  private readonly rendezVous = inject(RendezVousService);
  private readonly echeancier = inject(EcheancierService);
  private readonly suivi = inject(SuiviService);
  private readonly attribution = inject(AttributionService);
  private readonly http = inject(HttpClient);
  private readonly router = inject(Router);
  private readonly document = inject(DOCUMENT);

  protected readonly etapes = ETAPES;
  protected readonly brouillon = signal<BrouillonCommande>(brouillonVide());
  protected readonly zones = signal<ZoneLivraison[]>([]);
  protected readonly options = signal<OptionsCommande | null>(null);
  /** Paiement en plusieurs fois : versements proposés pour ce panier et cette zone (calculés par le serveur). */
  protected readonly propositions = signal<PropositionsEcheancier | null>(null);
  /** Étape ouverte (0 à 3) et étapes déjà validées (pour pouvoir y revenir). */
  protected readonly etape = signal(0);
  protected readonly jusquA = signal(0);
  protected readonly erreurs = signal<Erreurs>({});
  protected readonly envoi = signal(false);
  protected readonly echec = signal<ErreurCommande | null>(null);
  protected readonly pret = signal(false);
  /** Récapitulatif déplié sur ordinateur (colonne de droite), replié sur mobile : le formulaire passe d'abord. */
  protected readonly recapOuvert = signal(false);

  /** Une installation est au panier, à domicile : un créneau peut être choisi (jamais obligatoire). */
  protected readonly avecInstallation = computed(
    () => {
      const panier = this.panier.panier();
      // Sur commande : la date se choisit à l'arrivée de l'appareil, pas dans le tunnel
      return !this.retrait() && !!panier && !panier.surCommande && comprendInstallation(panier);
    },
  );
  /** Au moins un article sur commande : rien à payer maintenant, acompte (ou tout) demandé après vérification. */
  protected readonly surCommande = computed(() => this.panier.panier()?.surCommande === true);
  protected readonly acomptePourcent = computed(() => this.options()?.surCommande?.acomptePourcent ?? 50);
  protected readonly delaiVerification = computed(() => this.options()?.surCommande?.delaiVerificationHeures ?? 24);
  /** Montant affiché de l'acompte : le serveur le recalcule (arrondi au franc supérieur). */
  protected readonly acompteSurCommande = computed(() => acompteSurCommande(this.total(), this.acomptePourcent()));
  protected readonly creneaux = signal<CreneauxPanier | null>(null);
  protected readonly creneauPerdu = signal(false);
  protected readonly libelleChoix = computed(() => {
    const choix = this.brouillon().rendezVous;
    return choix ? libelleRendezVous(choix, this.creneaux()?.dureeCreneaux ?? 1) : null;
  });

  private restaure = false;
  private commencee = false;

  protected readonly zone = computed(() => this.zones().find((z) => z.id === this.brouillon().zoneId) ?? null);
  protected readonly retrait = computed(() => this.brouillon().modeLivraison === 'RETRAIT_MAGASIN');
  private readonly montants = computed(() => {
    const p = this.panier.panier();
    return p ? montantsCommande(p, this.zone(), this.retrait()) : null;
  });
  protected readonly frais = computed<number | null>(() => this.montants()?.frais ?? null);
  protected readonly installation = computed(() => this.montants()?.installation ?? 0);
  protected readonly deplacement = computed(() => this.montants()?.deplacement ?? 0);
  /** Total que le client voit, et que le serveur revérifie. */
  protected readonly total = computed(() => this.montants()?.total ?? 0);
  protected readonly blocage = computed(() => {
    const p = this.panier.panier();
    return p ? blocageInstallation(p, this.zone(), this.retrait()) : null;
  });
  protected readonly livraisonPossible = computed(() => {
    const o = this.options();
    return !!o && o.paiementLivraison && this.total() <= o.paiementLivraisonMax;
  });
  protected readonly modesDisponibles = computed<ModePaiement[]>(() => {
    const o = this.options();
    if (!o) return [];
    if (this.surCommande()) return ['ACOMPTE_SOLDE'];
    const modes: ModePaiement[] = [];
    if (o.paiementEnLigne) modes.push('MOBILE_MONEY');
    if (this.livraisonPossible()) modes.push('A_LA_LIVRAISON');
    const offres = this.propositions()?.offres ?? [];
    if (offres.some((o) => o.mode === 'ACOMPTE_SOLDE')) modes.push('ACOMPTE_SOLDE');
    if (offres.some((o) => o.mode === 'ECHELONNE')) modes.push('ECHELONNE');
    return modes;
  });
  /** L'offre choisie (acompte, ou un nombre de versements), avec le détail de chaque versement. */
  protected readonly offreChoisie = computed<OffreEcheancier | null>(() => {
    const b = this.brouillon();
    return (
      this.propositions()?.offres.find(
        (o) => o.mode === b.modePaiement && (o.mode === 'ACOMPTE_SOLDE' || o.nombre === b.nombreEcheances),
      ) ?? null
    );
  });
  protected readonly libelleAction = computed(() => {
    if (this.etape() < 3) return 'Continuer';
    if (this.surCommande()) return 'Confirmer la commande';
    const mode = this.brouillon().modePaiement;
    if (mode === 'A_LA_LIVRAISON' || (estFractionne(mode) && this.propositions()?.paiementManuel)) return 'Confirmer la commande';
    return estFractionne(mode) ? 'Payer le premier versement' : 'Payer maintenant';
  });
  protected readonly panierPret = computed(() => {
    const p = this.panier.panier();
    return !!p && !panierVide(p) && p.commandable;
  });

  constructor() {
    inject(SeoService).definirPage({ titre: 'Commander', indexable: false });
    // Sauvegarde des saisies (après la restauration, sinon un brouillon vide écraserait le vrai)
    effect(() => {
      const valeur = this.brouillon();
      if (this.restaure) ecrireSession(CLE_BROUILLON, JSON.stringify(valeur));
    });
    // Créneaux de la zone choisie, quand une installation est au panier
    effect(() => {
      const zone = this.brouillon().zoneId;
      if (this.pret() && zone !== null && this.avecInstallation()) void this.chargerCreneaux(zone);
    });
    // Versements proposés : relus quand la zone (donc le total) change, une fois sur l'étape de paiement
    effect(() => {
      const zone = this.retrait() ? null : this.brouillon().zoneId;
      const panier = this.panier.panier();
      if (this.pret() && panier && this.etape() >= 2) void this.chargerPropositions(zone);
    });
    afterNextRender(() => void this.demarrer());
  }

  private zonePropositions: number | null | undefined;
  private totalPropositions = -1;

  private async chargerPropositions(zone: number | null): Promise<void> {
    if (this.zonePropositions === zone && this.totalPropositions === this.total()) return;
    this.zonePropositions = zone;
    this.totalPropositions = this.total();
    try {
      this.propositions.set(await this.echeancier.proposer(zone));
    } catch {
      this.propositions.set(null);
    }
    // Un choix qui n'est plus proposé (zone changée, seuil) est oublié
    const b = this.brouillon();
    if (estFractionne(b.modePaiement) && !this.offreChoisie() && !this.surCommande()) {
      this.maj('modePaiement', null);
      this.maj('nombreEcheances', null);
    }
  }

  protected titre(o: OffreEcheancier): string {
    return titreOffre(o);
  }

  protected jour(date: string | null): string {
    return libelleEcheance(date);
  }

  protected offreActive(o: OffreEcheancier): boolean {
    return this.offreChoisie() === o;
  }

  /** Sur commande : acompte (faux) ou paiement complet (vrai), l'un comme l'autre demandé après vérification. */
  protected choisirSurCommande(complet: boolean): void {
    this.maj('modePaiement', 'ACOMPTE_SOLDE');
    this.maj('paiementComplet', complet);
  }

  protected choisirOffre(o: OffreEcheancier): void {
    this.maj('modePaiement', o.mode);
    this.maj('nombreEcheances', o.mode === 'ECHELONNE' ? o.nombre : null);
  }

  private async demarrer(): Promise<void> {
    this.brouillon.set(lireBrouillon(lireSession(CLE_BROUILLON)));
    this.restaure = true;
    this.recapOuvert.set(this.document.defaultView?.matchMedia('(min-width: 64rem)').matches ?? false);
    const [options, zones] = await Promise.allSettled([
      this.commandes.options(),
      firstValueFrom(this.http.get<ZoneLivraison[]>('/api/livraison/zones')),
      this.panier.charger(),
    ]);
    if (options.status === 'fulfilled') this.options.set(options.value);
    if (zones.status === 'fulfilled') this.zones.set(zones.value);
    // Zone déjà choisie sur la page panier
    if (this.brouillon().zoneId === null && this.panier.zoneId() !== null) {
      this.maj('zoneId', this.panier.zoneId());
    }
    if (!this.options()?.retraitMagasin && this.retrait()) this.maj('modeLivraison', 'DOMICILE');
    this.pret.set(true);
    const p = this.panier.panier();
    if (p && this.panierPret() && !this.commencee) {
      this.commencee = true;
      this.suivi.commencerCommande(articlesSuivis(p), Math.max(0, p.sousTotal - p.remise));
    }
  }

  protected maj<K extends keyof BrouillonCommande>(cle: K, valeur: BrouillonCommande[K]): void {
    this.brouillon.update((b) => ({ ...b, [cle]: valeur }));
    if (this.erreurs()[cle as keyof Erreurs]) this.erreurs.update((e) => ({ ...e, [cle]: undefined }));
  }

  private zoneChargee: number | null = null;

  private async chargerCreneaux(zoneId: number, force = false): Promise<void> {
    if (!force && this.zoneChargee === zoneId) return;
    this.zoneChargee = zoneId;
    try {
      const creneaux = await this.rendezVous.creneauxPanier(zoneId);
      this.creneaux.set(creneaux);
      // Un choix gardé en brouillon qui n'est plus proposé est oublié
      const choix = this.brouillon().rendezVous;
      if (choix && !creneaux.jours.some((j) => j.date === choix.date && j.creneaux.some((c) => c.creneau === choix.creneau && c.disponible))) {
        this.maj('rendezVous', null);
      }
    } catch {
      this.zoneChargee = null;
      this.creneaux.set(null);
      this.maj('rendezVous', null);
    }
  }

  protected choisirCreneau(choix: ChoixCreneau | null): void {
    this.creneauPerdu.set(false);
    this.maj('rendezVous', choix);
  }

  protected choisirZone(valeur: string): void {
    this.maj('rendezVous', null);
    this.creneaux.set(null);
    this.maj('zoneId', valeur ? Number(valeur) : null);
    if (valeur) this.erreurs.update((e) => ({ ...e, zone: undefined }));
  }

  /** Revenir sur une étape déjà validée pour la modifier. */
  protected ouvrir(index: number): void {
    if (index <= this.jusquA() && !this.envoi()) {
      this.etape.set(index);
      this.erreurs.set({});
    }
  }

  /** Bouton principal : valide l'étape ouverte puis passe à la suivante ; à la dernière, envoie la commande. */
  protected continuer(): void {
    if (this.envoi()) return;
    const b = this.brouillon();
    const etape = this.etape();
    const erreurs =
      etape === 0 ? erreursCoordonnees(b)
      : etape === 1 ? erreursLivraison(b)
      : etape === 2 ? erreursPaiement(b, this.modesDisponibles())
      : {};
    this.erreurs.set(erreurs);
    // Une installation qu'on ne peut pas faire bloque dès la livraison (le message est affiché à l'étape)
    if (etape >= 1 && this.blocage()) {
      this.etape.set(1);
      return;
    }
    if (aDesErreurs(erreurs)) {
      this.document.getElementById('erreur-etape')?.focus();
      return;
    }
    if (etape < 3) {
      this.suivreEtape(etape);
      this.etape.set(etape + 1);
      this.jusquA.update((j) => Math.max(j, etape + 1));
      return;
    }
    void this.envoyer();
  }

  private suivreEtape(etape: number): void {
    const p = this.panier.panier();
    if (!p) return;
    const lignes = articlesSuivis(p);
    const valeur = Math.max(0, p.sousTotal - p.remise);
    if (etape === 1) this.suivi.choisirLivraison(lignes, valeur, this.brouillon().modeLivraison, this.frais() ?? 0);
    if (etape === 2 && this.brouillon().modePaiement) {
      this.suivi.choisirPaiement(lignes, valeur, this.brouillon().modePaiement!);
    }
  }

  private async envoyer(): Promise<void> {
    const b = this.brouillon();
    this.echec.set(null);
    this.envoi.set(true);
    const domicile = b.modeLivraison === 'DOMICILE';
    const vide = (v: string) => (v.trim() ? v.trim() : null);
    const demande: CreationCommande = {
      nomComplet: b.nom.trim(),
      telephone: normaliserTelephone(b.telephone) ?? b.telephone,
      email: vide(b.email),
      modeLivraison: b.modeLivraison,
      zoneId: domicile ? b.zoneId : null,
      ville: domicile ? vide(b.ville) : null,
      quartier: domicile ? vide(b.quartier) : null,
      adresse: domicile ? vide(b.adresse) : null,
      pointDeRepere: domicile ? vide(b.pointDeRepere) : null,
      telephoneLivraison: domicile ? vide(b.telephoneLivraison) : null,
      modePaiement: b.modePaiement!,
      totalAttendu: this.total(),
      attribution: this.attribution.lire(),
      rendezVous: this.avecInstallation() ? b.rendezVous : null,
      nombreEcheances: b.modePaiement === 'ECHELONNE' ? b.nombreEcheances : null,
      paiementComplet: this.surCommande() ? b.paiementComplet : null,
    };
    try {
      const commande = await this.commandes.commander(demande);
      effacerSession(CLE_BROUILLON);
      this.restaure = false;
      if (commande.urlPaiement) {
        // Le lien de suivi est gardé le temps du paiement (cet onglet seulement) : au retour, la page de retour,
        // dont l'adresse ne contient pas ce jeton, peut proposer d'ouvrir le suivi
        ecrireSession('suivi_dernier', JSON.stringify({ numero: commande.numero, jeton: commande.jetonSuivi }));
        // Page du prestataire : le bouton reste désactivé jusqu'au départ de la page
        this.document.location.assign(commande.urlPaiement);
        return;
      }
      void this.panier.charger();
      await this.router.navigate(['/suivi', commande.jetonSuivi], {
        queryParams: { nouvelle: 1, ...(commande.paiementAReprendre ? { retour: 'reprise' } : {}) },
        replaceUrl: true,
      });
    } catch (e) {
      const erreur = e as ErreurCommande;
      this.echec.set(erreur);
      this.envoi.set(false);
      if (['CRENEAU_COMPLET', 'CRENEAU_NON_PROPOSE', 'JOUR_FERME'].includes(erreur.code) && b.zoneId !== null) {
        // Rien n'a été commandé : retour à l'étape de livraison pour choisir une autre date
        this.maj('rendezVous', null);
        this.creneauPerdu.set(true);
        this.etape.set(1);
        void this.chargerCreneaux(b.zoneId, true);
      }
      this.document.getElementById('erreur-commande')?.focus();
    }
  }

  protected revoirLePanier(): void {
    void this.panier.charger();
    void this.router.navigate(['/panier']);
  }
}

/** Acompte d'une commande sur commande : arrondi au franc supérieur, jamais plus que le total (même règle que le serveur). */
export function acompteSurCommande(total: number, pourcent: number): number {
  if (total <= 0) return 0;
  return Math.min(total, Math.max(1, Math.ceil((total * pourcent) / 100)));
}
