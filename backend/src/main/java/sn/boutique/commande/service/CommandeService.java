package sn.boutique.commande.service;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import sn.boutique.commande.modele.PackCommande;
import sn.boutique.marketing.service.EvaluationCodePromo;
import sn.boutique.pack.modele.ElementPack;
import sn.boutique.pack.modele.Pack;
import sn.boutique.pack.service.EtatPack;
import sn.boutique.pack.service.VentilationPack;
import sn.boutique.panier.dto.LignePackReponse;
import sn.boutique.panier.modele.LignePanierPack;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.regex.Pattern;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.installation.service.RendezVousService;
import sn.boutique.installation.dto.RendezVousDto.ChoixCreneau;
import sn.boutique.authentification.securite.GenerateurJetons;
import sn.boutique.catalogue.modele.MediaProduit;
import sn.boutique.catalogue.modele.Produit;
import sn.boutique.commande.depot.CommandeDepot;
import sn.boutique.commande.depot.ZoneLivraisonDepot;
import sn.boutique.commande.dto.CommandeCreeeReponse;
import sn.boutique.commande.dto.CreationCommandeRequete;
import sn.boutique.commande.modele.AdresseLivraison;
import sn.boutique.commande.modele.Commande;
import sn.boutique.commande.modele.LigneCommande;
import sn.boutique.commande.modele.ModeLivraison;
import sn.boutique.commande.modele.ModePaiement;
import sn.boutique.commande.modele.NumeroCommande;
import sn.boutique.commande.modele.Paiement;
import sn.boutique.commande.modele.StatutCommande;
import sn.boutique.commande.modele.TypeFournisseurPaiement;
import sn.boutique.commande.modele.TypeLigneCommande;
import sn.boutique.commande.modele.ZoneLivraison;
import sn.boutique.commande.paiement.PaiementService;
import sn.boutique.compte.depot.UtilisateurDepot;
import sn.boutique.compte.modele.Utilisateur;
import sn.boutique.contenu.depot.ParametresSiteDepot;
import sn.boutique.contenu.modele.RegimeTva;
import sn.boutique.installation.modele.Prestation;
import sn.boutique.contenu.modele.ParametresSite;
import sn.boutique.marketing.depot.CodePromoDepot;
import sn.boutique.marketing.modele.CodePromo;
import sn.boutique.marketing.service.ReservationCodePromo;
import sn.boutique.noyau.erreur.ConflitException;
import sn.boutique.noyau.erreur.RegleMetierException;
import sn.boutique.noyau.erreur.RessourceIntrouvableException;
import sn.boutique.noyau.telephone.TelephoneSenegal;
import sn.boutique.relationclient.service.TelephoneBloqueService;
import sn.boutique.echeancier.EcheancierService;
import sn.boutique.panier.dto.PanierReponse;
import sn.boutique.panier.modele.LignePanier;
import sn.boutique.panier.modele.Panier;
import sn.boutique.panier.service.PanierService;
import sn.boutique.panier.service.PanierService.Demandeur;
import sn.boutique.stock.service.StockService;

/**
 * Création d'une commande à partir du panier, <strong>en une seule transaction</strong> (ADR 0008) :
 * clé d'idempotence, contrôles, réservation du stock, réservation du code promo, lignes figées, historique,
 * vidage du panier. Une erreur, où qu'elle survienne, annule tout.
 * <p>
 * Le paiement en ligne n'est pas démarré ici (appel réseau à un prestataire) : il l'est juste après le commit par
 * {@link PriseDeCommandeService}. Si le prestataire ne répond pas, la commande existe, le stock est réservé, et le
 * client reprend le paiement depuis sa page de suivi.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CommandeService {

    private static final ZoneId DAKAR = ZoneId.of("Africa/Dakar");
    private static final Pattern FORMAT_CLE = Pattern.compile("[A-Za-z0-9_-]{16,64}");
    private static final Pattern CARACTERES_DE_CONTROLE = Pattern.compile("\\p{Cntrl}");
    private static final String AUTEUR_CLIENT = "CLIENT";
    /** Code de la ligne de déplacement du technicien (type FRAIS). */
    static final String CODE_DEPLACEMENT = "DEPLACEMENT";
    /** Délai pour verser la première échéance d'une commande en plusieurs fois. */
    private static final Duration DELAI_PREMIER_VERSEMENT = Duration.ofHours(24);

    private final CommandeDepot commandeDepot;
    private final ZoneLivraisonDepot zoneDepot;
    private final UtilisateurDepot utilisateurDepot;
    private final ParametresSiteDepot parametresDepot;
    private final CodePromoDepot codePromoDepot;
    private final PanierService panierService;
    private final StockService stockService;
    private final RendezVousService rendezVous;
    private final ReservationCodePromo reservationCodePromo;
    private final CleIdempotenceService cles;
    private final PaiementService paiementService;
    private final EcheancierService echeancier;
    private final TelephoneBloqueService telephonesBloques;
    private final FabriqueAttribution attributions;
    private final ApplicationEventPublisher evenements;
    private final Clock horloge;
    private final sn.boutique.surcommande.RegleSurCommande regleSurCommande;

    /**
     * Origine technique de la requête, enregistrée avec la commande (lutte contre la fraude).
     *
     * @param adresseIp adresse vue par le serveur (valve RemoteIp) ; jamais celle d'un en-tête falsifiable
     */
    public record ContexteRequete(String adresseIp, String userAgent) {
    }

    /**
     * Commande créée (ou retrouvée par sa clé d'idempotence).
     *
     * @param jetonSuivi jeton du lien de suivi : n'existe qu'ici, la base n'en garde que l'empreinte
     */
    public record Creation(Commande commande, boolean rejouee, String jetonSuivi) {

        @Override
        public String toString() {
            return "Creation[commande=" + commande.getNumero() + ", rejouee=" + rejouee + "]";
        }
    }

    @Transactional
    public CommandeCreeeReponse creer(Demandeur demandeur, String cle, CreationCommandeRequete requete,
                                      ContexteRequete contexte) {
        Creation creation = creerCommande(demandeur, cle, requete, contexte);
        return reponse(creation.commande(), creation.rejouee(), creation.jetonSuivi());
    }

    Creation creerCommande(Demandeur demandeur, String cle, CreationCommandeRequete requete,
                           ContexteRequete contexte) {
        if (cle == null || !FORMAT_CLE.matcher(cle).matches()) {
            throw new RegleMetierException("CLE_IDEMPOTENCE_INVALIDE",
                    "La demande n'est pas valide : rechargez la page et recommencez.");
        }
        String portee = portee(demandeur);
        CleIdempotenceService.Etat etat = cles.reserver(portee, cle, requete.empreinte());
        if (!etat.nouvelle()) {
            Commande commande = retrouver(etat, requete);
            // Le jeton n'est pas stocké : la réponse perdue ne peut pas être redonnée. Un nouveau jeton remplace
            // l'ancien, et le nouveau lien est renvoyé au client (e-mail, message) puisque l'ancien est mort.
            String jeton = commande.renouvelerJetonSuivi();
            evenements.publishEvent(new LienSuiviRenouvele(commande.getId(), jeton));
            return new Creation(commande, true, jeton);
        }

        ParametresSite parametres = parametresDepot.findById(ParametresSite.ID_UNIQUE)
                .orElseThrow(() -> new IllegalStateException("Paramètres du site absents"));
        Panier panier = panierService.panierPourCommande(demandeur)
                .orElseThrow(() -> new RegleMetierException("PANIER_VIDE", "Votre panier est vide."));
        ZoneLivraison zone = controlerLivraison(requete, parametres);
        PanierReponse montants = panierService.calculer(panier, zone);
        controlerInstallation(montants, zone);
        controlerPanier(montants, requete);
        sn.boutique.surcommande.RegleSurCommande.Reglage surCommande = regleSurCommande.lire();
        boolean commandeSurCommande = montants.surCommande();
        if (commandeSurCommande) {
            controlerSurCommande(requete, surCommande, parametres);
        } else {
            controlerPaiement(requete.modePaiement(), montants.total(), requete.telephone(), parametres);
        }

        Utilisateur utilisateur = demandeur.utilisateurId() == null ? null
                : utilisateurDepot.getReferenceById(demandeur.utilisateurId());
        String telephone = TelephoneSenegal.normaliserOuEchouer(requete.telephone());
        reserverCodePromo(montants, demandeur, telephone);

        Instant maintenant = horloge.instant();
        boolean enLigne = requete.modePaiement().enLigne();
        Commande commande = new Commande(
                NumeroCommande.formater(maintenant.atZone(DAKAR).getYear(), commandeDepot.prochaineValeurNumero()),
                email(requete.email(), utilisateur), telephone, requete.modeLivraison(), requete.modePaiement());
        commande.setNomClient(nettoyer(requete.nomComplet(), 120));
        commande.setUtilisateur(utilisateur);
        commande.setZoneLivraison(zone);
        commande.setAdresseLivraison(adresse(requete, telephone));
        commande.setFraisLivraison(montants.fraisLivraison() == null ? 0 : montants.fraisLivraison());
        commande.setRemise(montants.remise());
        commande.setCodePromo(montants.codePromo() == null ? null : montants.codePromo().code());
        commande.setAttribution(attributions.construire(requete.attribution(), contexte.adresseIp(), contexte.userAgent()));
        String jetonSuivi = commande.renouvelerJetonSuivi();
        // Taux de TVA figé sur chaque ligne : le réglage du site peut changer sans toucher cette commande
        int tauxTvaBp = parametres.getFactureRegimeTva() == RegimeTva.ASSUJETTI ? parametres.getFactureTauxTvaBp() : 0;
        boolean installationDemandee = false;
        for (LignePanier ligne : panier.getLignes()) {
            LigneCommande produit = commande.ajouterLigne(ligne.getVariante(),
                    imagePrincipale(ligne.getVariante().getProduit()), ligne.getQuantite());
            produit.figerTauxTva(tauxTvaBp);
            if (commandeSurCommande && PanierService.ligneSurCommande(ligne.getVariante(), ligne.getQuantite(), surCommande)) {
                // Délai promis figé : un changement de réglage ensuite ne touche pas cette commande
                produit.marquerSurCommande(ligne.getVariante().getDelaiSurCommandeJours());
            }
            Prestation prestation = PanierService.prestationActive(ligne.getVariante());
            if (ligne.isAvecInstallation() && prestation != null) {
                // Ligne de service liée au produit installé : libellé, prix et quantité figés à la commande
                LigneCommande installation = commande.ajouterLigneService(TypeLigneCommande.PRESTATION, produit,
                        prestation.getCode(), prestation.libelleFacture(), prestation.getPrix(), ligne.getQuantite());
                installation.setPrestation(prestation);
                installation.figerTauxTva(tauxTvaBp);
                installationDemandee = true;
            }
        }
        Instant instantPacks = horloge.instant();
        for (LignePanierPack ligne : panier.getPacks()) {
            installationDemandee |= ajouterPack(commande, ligne, montants, tauxTvaBp, instantPacks);
        }
        if (installationDemandee && zone.getSupplementDeplacement() > 0) {
            // Un seul déplacement par visite : même client, même adresse, même commande
            commande.ajouterLigneService(TypeLigneCommande.FRAIS, null, CODE_DEPLACEMENT,
                    "Déplacement du technicien – " + zone.getNom(), zone.getSupplementDeplacement(), 1)
                    .figerTauxTva(tauxTvaBp);
        }
        commande.recalculerTotaux();
        if (commande.getTotal() != montants.total()) {
            // Ne devrait jamais arriver : le panier et la commande utilisent les mêmes lignes et les mêmes frais
            throw new IllegalStateException("Total de la commande %s (%d) différent du panier (%d)"
                    .formatted(commande.getNumero(), commande.getTotal(), montants.total()));
        }
        if (commandeSurCommande) {
            // Rien à payer avant la vérification chez le fournisseur : pas d'heure limite tant que l'acompte n'est pas
            // demandé (expire_le vide, l'expiration automatique ne la voit pas)
            commande.initialiserStatut(StatutCommande.EN_ATTENTE_PAIEMENT, AUTEUR_CLIENT,
                    "Commande sur commande : vérification chez le fournisseur avant la demande d'acompte");
            commande.setExpireLe(null);
            commande.setSurCommandeEtape(sn.boutique.commande.modele.EtapeSurCommande.A_VERIFIER);
            commande.setSurCommandePaiementComplet(Boolean.TRUE.equals(requete.paiementComplet()));
        } else if (requete.modePaiement().avecEcheancier()) {
            // Le premier versement confirme la commande ; sans lui, le stock n'est gardé que 24 h
            commande.initialiserStatut(StatutCommande.EN_ATTENTE_PAIEMENT, AUTEUR_CLIENT,
                    "Commande créée, paiement en plusieurs fois : en attente du premier versement");
            commande.setExpireLe(maintenant.plus(DELAI_PREMIER_VERSEMENT));
        } else if (enLigne) {
            commande.initialiserStatut(StatutCommande.EN_ATTENTE_PAIEMENT, AUTEUR_CLIENT, "Commande créée");
            commande.setExpireLe(maintenant.plus(Duration.ofMinutes(parametres.getDelaiPaiementMobileMinutes())));
        } else {
            commande.initialiserStatut(StatutCommande.EN_ATTENTE_CONFIRMATION, AUTEUR_CLIENT,
                    "Commande créée, paiement à la livraison : en attente de l'appel du service client");
            commande.setExpireLe(maintenant.plus(Duration.ofHours(parametres.getPaiementLivraisonDelaiAnnulationHeures())));
            commande.getPaiements().add(new Paiement(commande, TypeFournisseurPaiement.A_LA_LIVRAISON,
                    commande.getTotal()));
        }
        commandeDepot.saveAndFlush(commande);

        if (commandeSurCommande) {
            stockService.reserverSaufSurCommande(commande);
            echeancier.creerPlanSurCommande(commande, surCommande.acomptePourcent(), commande.isSurCommandePaiementComplet());
        } else {
            stockService.reserver(commande);
            if (requete.modePaiement().avecEcheancier()) {
                echeancier.creerPlan(commande, requete.nombreEcheances(), echeancier.produitsDeLaCommande(commande.getId()));
            }
        }
        // Sur commande : le jour d'arrivée n'est pas connu, le créneau se fixe plus tard (rendez-vous « à fixer »)
        planifierInstallation(commande, zone, commandeSurCommande ? null : requete.rendezVous());
        panierService.vider(panier);
        cles.lier(portee, cle, commande.getId());
        evenements.publishEvent(new CommandeCreee(commande.getId(), jetonSuivi));
        log.info("Commande {} créée ({} FCFA, {})", commande.getNumero(), commande.getTotal(),
                commande.getModePaiement());
        return new Creation(commande, false, jetonSuivi);
    }

    /**
     * Le pack devient plusieurs lignes ordinaires (PRODUIT et PRESTATION) au prix ventilé, regroupées sous le pack
     * commandé (docs/decisions/0018).
     *
     * @return vrai si le pack comprend une installation
     */
    private boolean ajouterPack(Commande commande, LignePanierPack ligne, PanierReponse montants, int tauxTvaBp,
                                Instant instant) {
        Pack pack = ligne.getPack();
        EtatPack.Image image = EtatPack.image(pack);
        boolean remisable = false;
        if (montants.remise() > 0 && montants.codePromo() != null) {
            CodePromo code = codePromoDepot.findByCode(montants.codePromo().code()).orElseThrow();
            remisable = EvaluationCodePromo.eligible(code, PanierService.lignePromo(pack, ligne.getQuantite() * pack.getPrix()));
        }
        PackCommande commandePack = commande.ajouterPack(pack, image == null ? null : image.url(), ligne.getQuantite(),
                remisable);
        List<ElementPack> elements = pack.elementsOrdonnes();
        Map<Prestation, LigneCommande> installees = new HashMap<>();
        for (VentilationPack.Part part : VentilationPack.ventiler(pack.getPrix(), EtatPack.elements(pack),
                ligne.getQuantite())) {
            ElementPack element = elements.get(part.element());
            LigneCommande creee;
            if (element.estProduit()) {
                creee = commande.ajouterLigneDePack(commandePack, element.getVariante(),
                        imagePrincipale(element.getVariante().getProduit()), part.prixUnitaire(), part.quantite());
                Prestation duProduit = PanierService.prestationActive(element.getVariante());
                if (duProduit != null) {
                    installees.putIfAbsent(duProduit, creee);
                }
            } else {
                Prestation prestation = element.getPrestation();
                creee = commande.ajouterLigneService(TypeLigneCommande.PRESTATION, installees.get(prestation),
                        prestation.getCode(), prestation.libelleFacture(), part.prixUnitaire(), part.quantite());
                creee.setPrestation(prestation);
                creee.rattacherServiceAuPack(commandePack);
            }
            creee.figerTauxTva(tauxTvaBp);
        }
        return pack.avecInstallation();
    }

    // ------------------------------------------------------------------ idempotence

    /** Clé liée au client : un compte, ou le panier invité (empreinte du jeton du cookie). */
    private static String portee(Demandeur demandeur) {
        if (demandeur.utilisateurId() != null) {
            return "u:" + demandeur.utilisateurId();
        }
        String jeton = demandeur.jetonInvite();
        if (jeton == null || jeton.isBlank()) {
            throw new RegleMetierException("PANIER_VIDE", "Votre panier est vide.");
        }
        return "i:" + GenerateurJetons.empreinte(jeton);
    }

    private Commande retrouver(CleIdempotenceService.Etat etat, CreationCommandeRequete requete) {
        if (!requete.empreinte().equals(etat.empreinte())) {
            throw new ConflitException("CLE_IDEMPOTENCE_REUTILISEE",
                    "Cette demande a déjà servi pour une autre commande : rechargez la page et recommencez.");
        }
        if (etat.commandeId() == null) {
            throw new ConflitException("COMMANDE_EN_COURS",
                    "Votre commande est en cours de traitement : patientez un instant.");
        }
        // Verrouillée : deux rejeux simultanés se suivent au lieu de se disputer le jeton
        return commandeDepot.findByIdPourMiseAJour(etat.commandeId())
                .orElseThrow(() -> new RessourceIntrouvableException("Commande", etat.commandeId()));
    }

    // ------------------------------------------------------------------ contrôles

    private ZoneLivraison controlerLivraison(CreationCommandeRequete requete, ParametresSite parametres) {
        if (requete.modeLivraison() == ModeLivraison.RETRAIT_MAGASIN) {
            if (!parametres.isBoutiquePhysique()) {
                throw new RegleMetierException("RETRAIT_INDISPONIBLE",
                        "Le retrait en boutique n'est pas proposé : choisissez la livraison à domicile.");
            }
            return null;
        }
        ZoneLivraison zone = requete.zoneId() == null ? null
                : zoneDepot.findById(requete.zoneId()).filter(ZoneLivraison::isActif).orElse(null);
        if (zone == null) {
            throw new RegleMetierException("ZONE_INVALIDE", "Choisissez une zone de livraison.");
        }
        if (vide(requete.ville()) || vide(requete.quartier()) || (vide(requete.adresse())
                && vide(requete.pointDeRepere()))) {
            throw new RegleMetierException("ADRESSE_INCOMPLETE",
                    "Indiquez la ville, le quartier, et l'adresse ou un point de repère.");
        }
        return zone;
    }

    /** L'installation se fait chez le client, dans une zone où nous intervenons. */
    /**
     * Une commande avec installation a un rendez-vous « à fixer » ; le créneau choisi dans le tunnel est réservé aussitôt
     * (s'il vient d'être pris, toute la commande est refusée et le client en choisit un autre). Une visite par commande :
     * sa durée est celle de la prestation la plus longue.
     */
    private void planifierInstallation(Commande commande, ZoneLivraison zone, ChoixCreneau choix) {
        // type-ligne: tous — seules les lignes qui désignent une prestation comptent ; un pack a sa propre durée
        int duree = commande.getLignes().stream().filter(l -> l.getPrestation() != null)
                .mapToInt(l -> l.getPackCommande() == null ? l.getPrestation().getDureeCreneaux()
                        : l.getPackCommande().getDureeCreneaux())
                .max().orElse(0);
        if (duree == 0) {
            return;
        }
        rendezVous.creer(commande.getId(), zone.getId(), duree);
        if (choix != null) {
            rendezVous.choisirALaCommande(commande.getId(), choix.date(), choix.creneau());
        }
    }

    private void controlerInstallation(PanierReponse montants, ZoneLivraison zone) {
        boolean installation = montants.lignes().stream()
                .anyMatch(l -> l.installation() != null && l.installation().choisie())
                || montants.packs().stream().anyMatch(LignePackReponse::avecInstallation);
        if (!installation) {
            return;
        }
        if (zone == null) {
            throw new RegleMetierException("INSTALLATION_SANS_LIVRAISON",
                    "L'installation se fait chez vous : choisissez la livraison à domicile, ou retirez l'installation.");
        }
        if (!zone.isInstallationDisponible()) {
            throw new RegleMetierException("INSTALLATION_NON_DISPONIBLE_ZONE",
                    "L'installation n'est pas proposée dans la zone « %s ». Retirez l'installation de votre panier ou contactez-nous."
                            .formatted(zone.getNom()));
        }
    }

    private static void controlerPanier(PanierReponse montants, CreationCommandeRequete requete) {
        if (montants.lignes().isEmpty() && montants.packs().isEmpty()) {
            throw new RegleMetierException("PANIER_VIDE", "Votre panier est vide.");
        }
        if (montants.codePromo() != null && !montants.codePromo().valide()) {
            throw new RegleMetierException(montants.codePromo().erreur(), montants.codePromo().message());
        }
        if (!montants.commandable()) {
            throw new ConflitException(montants.prixModifies() ? "PRIX_MODIFIES" : "PANIER_NON_COMMANDABLE",
                    montants.prixModifies()
                            ? "Le prix d'un article a changé : vérifiez votre panier avant de commander."
                            : "Un article n'est plus disponible dans la quantité demandée : vérifiez votre panier.");
        }
        if (requete.totalAttendu() != montants.total()) {
            throw new ConflitException("TOTAL_MODIFIE",
                    "Le total de votre commande a changé : il est maintenant de %d FCFA. Vérifiez-le avant de payer."
                            .formatted(montants.total()));
        }
    }

    /**
     * Commande avec au moins une ligne sur commande : rien n'est payé maintenant. Seul l'acompte (ou le paiement complet)
     * après vérification est possible, jamais le paiement à la livraison sans acompte. Mêmes protections que le paiement à
     * la livraison contre les commandes abusives : numéro bloqué, et limite des commandes en attente par numéro.
     */
    private void controlerSurCommande(CreationCommandeRequete requete, sn.boutique.surcommande.RegleSurCommande.Reglage r,
                                      ParametresSite parametres) {
        if (!r.active() || !r.encaissementPossible()) {
            throw new ConflitException("SUR_COMMANDE_INDISPONIBLE",
                    "Un article de votre panier n'est plus disponible : vérifiez votre panier.");
        }
        if (requete.modePaiement() != ModePaiement.ACOMPTE_SOLDE) {
            throw new RegleMetierException("MODE_PAIEMENT_SUR_COMMANDE",
                    "Un article est sur commande : rien à payer maintenant. Choisissez l'acompte ou le paiement complet, "
                            + "demandé après notre vérification chez le fournisseur.");
        }
        String telephone = TelephoneSenegal.normaliserOuEchouer(requete.telephone());
        if (telephonesBloques.estBloque(telephone)) {
            throw new RegleMetierException("SUR_COMMANDE_INDISPONIBLE", TelephoneBloqueService.MESSAGE_CLIENT_SUR_COMMANDE);
        }
        long enAttente = commandeDepot.compterSurCommandeSansAcompte(telephone);
        if (enAttente >= parametres.getPaiementLivraisonMaxNonConfirmees()) {
            throw new RegleMetierException("SUR_COMMANDE_LIMITE",
                    "Vous avez déjà %d commande(s) sur commande en attente d'acompte : notre équipe vous contacte avant "
                            .formatted(enAttente) + "toute nouvelle commande de ce type.");
        }
    }

    private void controlerPaiement(ModePaiement mode, long total, String telephone, ParametresSite parametres) {
        if (mode.avecEcheancier()) {
            return; // règles contrôlées par l'échéancier, avec le total de la commande (EcheancierService.creerPlan)
        }
        if (mode.enLigne()) {
            if (!paiementService.enLigneDisponible()) {
                throw new RegleMetierException("MODE_PAIEMENT_INDISPONIBLE",
                        "Le paiement en ligne n'est pas disponible pour le moment : choisissez le paiement à la "
                                + "livraison ou contactez-nous.");
            }
            return;
        }
        if (mode != ModePaiement.A_LA_LIVRAISON || !parametres.isPaiementLivraisonActif()) {
            throw new RegleMetierException("MODE_PAIEMENT_INDISPONIBLE", "Ce mode de paiement n'est pas proposé.");
        }
        if (total > parametres.getPaiementLivraisonMontantMax()) {
            throw new RegleMetierException("PAIEMENT_LIVRAISON_MONTANT_MAX",
                    "Le paiement à la livraison est limité à %d FCFA : payez en ligne pour cette commande."
                            .formatted(parametres.getPaiementLivraisonMontantMax()));
        }
        String telephoneNormalise = TelephoneSenegal.normaliserOuEchouer(telephone);
        // Numéro bloqué par l'équipe : seul le paiement à la livraison est refusé (message neutre, sans motif)
        if (telephonesBloques.estBloque(telephoneNormalise)) {
            throw new RegleMetierException("PAIEMENT_LIVRAISON_INDISPONIBLE", TelephoneBloqueService.MESSAGE_CLIENT);
        }
        long enAttente = commandeDepot.countByTelephoneClientAndStatutAndModePaiement(telephoneNormalise,
                StatutCommande.EN_ATTENTE_CONFIRMATION, ModePaiement.A_LA_LIVRAISON);
        if (enAttente >= parametres.getPaiementLivraisonMaxNonConfirmees()) {
            throw new RegleMetierException("PAIEMENT_LIVRAISON_LIMITE",
                    "Vous avez déjà %d commande(s) à la livraison en attente de confirmation : notre équipe vous "
                            .formatted(enAttente) + "appelle. Vous pouvez payer en ligne cette nouvelle commande.");
        }
    }

    /**
     * Utilisation du code promo réservée maintenant, rendue si la commande est annulée ou expire. Plafond total
     * (UPDATE conditionnel) puis plafond par client (compte, ou numéro de téléphone pour un invité).
     */
    private void reserverCodePromo(PanierReponse montants, Demandeur demandeur, String telephone) {
        if (montants.codePromo() == null) {
            return;
        }
        String code = montants.codePromo().code();
        if (!reservationCodePromo.reserver(code)) {
            throw new RegleMetierException("CODE_PROMO_EPUISE",
                    "Ce code promo a atteint son nombre maximal d'utilisations.");
        }
        CodePromo codePromo = codePromoDepot.findByCode(code).orElseThrow();
        if (codePromo.getUtilisationsParClient() != null) {
            long deja = demandeur.utilisateurId() != null
                    ? commandeDepot.countByUtilisateurIdAndCodePromoAndStatutNot(demandeur.utilisateurId(), code,
                            StatutCommande.ANNULEE)
                    : commandeDepot.countByTelephoneClientAndCodePromoAndStatutNot(telephone, code,
                            StatutCommande.ANNULEE);
            if (deja >= codePromo.getUtilisationsParClient()) {
                throw new RegleMetierException("CODE_PROMO_DEJA_UTILISE", "Vous avez déjà utilisé ce code promo.");
            }
        }
    }

    // ------------------------------------------------------------------ construction

    private static String email(String saisie, Utilisateur utilisateur) {
        String email = nettoyer(saisie, 254);
        if (email == null && utilisateur != null) {
            return utilisateur.getEmail();
        }
        return email == null ? null : email.toLowerCase(java.util.Locale.ROOT);
    }

    private static AdresseLivraison adresse(CreationCommandeRequete requete, String telephone) {
        String telephoneLivraison = requete.telephoneLivraison() == null || requete.telephoneLivraison().isBlank()
                ? telephone : requete.telephoneLivraison();
        if (requete.modeLivraison() == ModeLivraison.RETRAIT_MAGASIN) {
            return null;
        }
        return new AdresseLivraison(nettoyer(requete.nomComplet(), 120), telephoneLivraison,
                nettoyer(requete.ville(), 80), nettoyer(requete.quartier(), 80),
                nettoyer(requete.adresse(), 255), nettoyer(requete.pointDeRepere(), 255));
    }

    private static String imagePrincipale(Produit produit) {
        return produit.getMedias().stream().filter(MediaProduit::isPrincipal).findFirst()
                .map(MediaProduit::getUrl).orElse(null);
    }

    /** Sans caractères de contrôle (journaux, e-mails), espaces superflus retirés, tronqué ; vide devient null. */
    static String nettoyer(String texte, int longueurMax) {
        if (texte == null) {
            return null;
        }
        String propre = CARACTERES_DE_CONTROLE.matcher(texte).replaceAll(" ").strip();
        if (propre.isEmpty()) {
            return null;
        }
        return propre.length() > longueurMax ? propre.substring(0, longueurMax) : propre;
    }

    private static boolean vide(String texte) {
        return texte == null || texte.isBlank();
    }

    private static CommandeCreeeReponse reponse(Commande commande, boolean rejouee, String jetonSuivi) {
        return new CommandeCreeeReponse(commande.getNumero(), jetonSuivi, commande.getStatut(),
                commande.getModePaiement(), commande.getTotal(), commande.getExpireLe(), null, false, rejouee,
                commande.estSurCommande());
    }

    /**
     * Publié dans la transaction de création ; les écouteurs agissent après le commit. Porte le jeton de suivi en
     * clair (en mémoire seulement) pour le lien envoyé au client : jamais journalisé.
     */
    public record CommandeCreee(long commandeId, String jetonSuivi) {

        @Override
        public String toString() {
            return "CommandeCreee[commandeId=" + commandeId + "]";
        }
    }

    /** Un nouveau lien de suivi a remplacé l'ancien (requête rejouée, demande du service client). */
    public record LienSuiviRenouvele(long commandeId, String jetonSuivi) {

        @Override
        public String toString() {
            return "LienSuiviRenouvele[commandeId=" + commandeId + "]";
        }
    }
}
