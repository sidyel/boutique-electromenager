import { DOCUMENT } from '@angular/common';
import { Injectable, effect, inject, untracked } from '@angular/core';

import { ModeLivraison, ModePaiement, ProduitResume } from '../api/modeles';
import { ChoixConsentement, ConsentementService } from '../consentement/consentement.service';
import { PlateformeService } from '../plateforme.service';
import {
  CONSENT_MODE_REFUSE,
  FenetreRegies,
  consentModePour,
  preparerDataLayer,
  preparerFbq,
} from './regies';

/** Liste de produits vue : `item_list_id` GA4 (« accueil-nouveautes », « categorie-pc-portables »…). */
export interface ListeSuivie {
  id: string;
  nom: string;
}

/** Article d'un événement de panier ou de commande : `sku` = `item_id` GA4 = `content_ids` Meta = id des flux. */
export interface ArticleSuivi {
  sku: string;
  nom: string;
  marque: string;
  categorie: string;
  variante: string;
  prix: number;
  quantite: number;
}

export type OrigineWhatsApp =
  | 'flottant'
  | 'entete'
  | 'pied-de-page'
  | 'fiche-produit'
  | 'liste-vide'
  | 'recherche-vide';

/**
 * Point d'entrée UNIQUE du suivi publicitaire (CLAUDE.md, « Règles de suivi publicitaire »).
 * Aucun composant n'appelle gtag ou fbq directement.
 *
 * Phase 3 : méthodes vides, appelées aux bons endroits. La phase 7 les remplit (dataLayer au format
 * e-commerce GA4, pixel Meta, event_id partagé avec l'API Conversions, consentement), sans toucher aux
 * composants. Les identifiants produit transmis sont toujours le SKU de la variante (= id des flux).
 *
 * Consentement (7a) : dès la création, le service prépare `dataLayer` et `fbq` et y pousse « tout refusé »
 * (Google Consent Mode v2, `fbq('consent', 'revoke')`), puis chaque choix du visiteur. Aucun script de régie
 * n'est encore chargé à ce stade : les appels attendent dans les files que GTM et le pixel rejoueront.
 * Rien de tout cela ne s'exécute pendant le rendu serveur ni dans l'administration (le service n'y est pas utilisé).
 */
@Injectable({ providedIn: 'root' })
export class SuiviService {
  private readonly document = inject(DOCUMENT);
  private readonly navigateur = inject(PlateformeService).estNavigateur;
  private readonly consentement = inject(ConsentementService);
  private regiesPreparees = false;

  constructor() {
    effect(() => {
      const choix = this.consentement.choix();
      if (this.navigateur) untracked(() => this.appliquerConsentement(choix));
    });
  }

  /** Pousse le consentement dans `dataLayer` (Consent Mode v2) et dans la file du pixel Meta. */
  private appliquerConsentement(choix: ChoixConsentement | null): void {
    const fenetre = this.document.defaultView as (Window & FenetreRegies) | null;
    if (!fenetre) return;
    preparerDataLayer(fenetre);
    const fbq = preparerFbq(fenetre);
    if (!this.regiesPreparees) {
      // La valeur par défaut doit précéder toute autre commande ; `wait_for_update` laisse le temps de lire le choix
      fenetre.gtag?.('consent', 'default', { ...CONSENT_MODE_REFUSE, wait_for_update: 500 });
      fbq('consent', 'revoke');
      this.regiesPreparees = true;
    }
    if (choix) {
      fenetre.gtag?.('consent', 'update', consentModePour(choix));
      fbq('consent', choix.publicite ? 'grant' : 'revoke');
    }
  }

  /** Fiche produit affichée (view_item / ViewContent). */
  voirProduit(_produit: ProduitResume): void {}

  /** Liste de produits affichée (view_item_list). */
  voirListe(_liste: ListeSuivie, _produits: readonly ProduitResume[]): void {}

  /** Clic sur une carte produit dans une liste (select_item). */
  choisirProduit(_liste: ListeSuivie, _produit: ProduitResume, _position: number): void {}

  /** Recherche validée (search / Search). */
  rechercher(_terme: string): void {}

  /** Ajout au panier (add_to_cart / AddToCart). */
  ajouterAuPanier(_sku: string, _prix: number, _quantite: number): void {}

  /**
   * Panier affiché (view_cart) : page panier ou ouverture du tiroir. Lignes commandables seulement, aux prix
   * recalculés par le serveur ; `valeur` = sous-total moins la remise (hors livraison).
   */
  voirPanier(_lignes: readonly ArticleSuivi[], _valeur: number): void {}

  /** Tunnel de commande ouvert (begin_checkout / InitiateCheckout). Une fois par visite du tunnel. */
  commencerCommande(_lignes: readonly ArticleSuivi[], _valeur: number): void {}

  /** Mode de livraison validé (add_shipping_info) ; `frais` en FCFA, 0 si offerts ou retrait. */
  choisirLivraison(_lignes: readonly ArticleSuivi[], _valeur: number, _mode: ModeLivraison, _frais: number): void {}

  /** Mode de paiement validé (add_payment_info / AddPaymentInfo). */
  choisirPaiement(_lignes: readonly ArticleSuivi[], _valeur: number, _mode: ModePaiement): void {}

  /**
   * Achat (purchase / Purchase) : appelé une seule fois par commande, quand le serveur a confirmé la vente
   * (commande payée ou confirmée par téléphone), jamais sur la seule foi du retour du navigateur.
   * `idEvenement` (« achat-CMD-… ») est partagé avec l'API Conversions pour le dédoublonnage.
   */
  achat(_numero: string, _lignes: readonly ArticleSuivi[], _valeur: number, _idEvenement: string): void {}

  /** Bannière promotionnelle vue ou cliquée (view_promotion / select_promotion). */
  voirPromotion(_idBanniere: number, _titre: string | null): void {}

  choisirPromotion(_idBanniere: number, _titre: string | null): void {}

  /**
   * Ouverture de WhatsApp (contact / Contact) : bouton flottant, en-tête, fiche produit, et demande
   * d'un produit introuvable (liste vide, recherche sans résultat).
   */
  contactWhatsApp(_origine: OrigineWhatsApp, _sku?: string): void {}

  /** Appel téléphonique depuis le site (contact). */
  contactTelephone(_origine: 'entete' | 'pied-de-page'): void {}
}
