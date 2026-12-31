package sn.boutique.contenu.service;

import java.lang.reflect.RecordComponent;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;

import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.administration.journal.JournalAdministration;
import sn.boutique.catalogue.evenement.DonneesPubliquesModifiees;
import sn.boutique.catalogue.service.ProprietesAccueil;
import sn.boutique.commande.depot.ZoneLivraisonDepot;
import sn.boutique.commande.facture.MentionsFactureService;
import sn.boutique.contenu.depot.PageStatiqueDepot;
import sn.boutique.contenu.depot.ParametresSiteDepot;
import sn.boutique.contenu.dto.ParametresSiteAdmin;
import sn.boutique.contenu.dto.ParametresSiteAdmin.BoutiquePhysique;
import sn.boutique.contenu.dto.ParametresSiteAdmin.Coordonnees;
import sn.boutique.contenu.dto.ParametresSiteAdmin.ElementConfianceSaisi;
import sn.boutique.contenu.dto.ParametresSiteAdmin.FicheProduit;
import sn.boutique.contenu.dto.ParametresSiteAdmin.Identite;
import sn.boutique.contenu.dto.ParametresSiteAdmin.Livraison;
import sn.boutique.contenu.dto.ParametresSiteAdmin.ModesPaiementActifs;
import sn.boutique.contenu.dto.ParametresSiteAdmin.PaiementLivraison;
import sn.boutique.contenu.dto.ParametresSiteAdmin.SurCommande;
import sn.boutique.contenu.dto.ParametresSiteAdmin.Point;
import sn.boutique.contenu.dto.ParametresSiteAdmin.Point.Gravite;
import sn.boutique.contenu.dto.ParametresSiteAdmin.Promesses;
import sn.boutique.contenu.dto.ParametresSiteAdmin.Retours;
import sn.boutique.contenu.dto.ParametresSiteAdmin.Suivi;
import sn.boutique.contenu.modele.ElementConfiance;
import sn.boutique.contenu.modele.HoraireOuverture;
import sn.boutique.contenu.modele.ParametresSite;
import sn.boutique.contenu.modele.RegimeTva;
import sn.boutique.marketing.modele.DevisePublicite;
import sn.boutique.marketing.service.conversion.RelanceConversions;
import sn.boutique.noyau.config.ProprietesBoutique;
import sn.boutique.noyau.erreur.AvertissementRequisException;
import sn.boutique.noyau.erreur.ConflitException;
import sn.boutique.noyau.erreur.ParametreInvalideException;
import sn.boutique.noyau.erreur.RegleMetierException;

/**
 * Écran des paramètres du site (phase 6e) : lecture rangée par section, écriture section par section.
 * <p>
 * Chaque écriture : vérifie la version lue par l'administrateur (sinon 409 {@code MODIFICATION_CONCURRENTE}, rien
 * d'écrasé), valide la cohérence, détecte les textes qui citent un moyen de paiement inactif (409 {@code AVERTISSEMENT}
 * tant que l'appelant ne confirme pas), journalise l'avant et l'après, puis vide les caches publics après la validation.
 */
@Service
@RequiredArgsConstructor
public class ParametresSiteAdminService {

    /** Réseaux acceptés : la clé est celle publiée dans {@code liensReseauxSociaux}. */
    static final Set<String> RESEAUX = Set.of("facebook", "instagram", "tiktok", "x", "youtube", "linkedin");

    private final ParametresSiteDepot depot;
    private final ParametresService parametresService;
    private final ZoneLivraisonDepot zonesDepot;
    private final PageStatiqueDepot pagesDepot;
    private final ProprietesAccueil proprietesAccueil;
    private final ProprietesBoutique proprietesBoutique;
    private final ApplicationEventPublisher evenements;
    private final JournalAdministration journal;
    private final RelanceConversions relanceConversions;
    /** Paresseux : la règle dépend du paiement, qui dépend des paramètres. */
    private final org.springframework.beans.factory.ObjectProvider<sn.boutique.surcommande.RegleSurCommande> regleSurCommande;

    @Transactional(readOnly = true)
    public ParametresSiteAdmin lire() {
        return depuis(depot.lire());
    }

    // ---------------------------------------------------------------------------------------------------------
    // Écritures, une par section
    // ---------------------------------------------------------------------------------------------------------

    @Transactional
    public ParametresSiteAdmin modifierIdentite(long version, Identite s) {
        return appliquer("identite", version, true, ParametresSiteAdmin::identite,
                p -> p.setNomSite(s.nomSite().strip()), Map.of());
    }

    @Transactional
    public ParametresSiteAdmin modifierCoordonnees(long version, Coordonnees s) {
        Map<String, String> reseaux = new LinkedHashMap<>();
        s.reseauxSociaux().forEach((reseau, lien) -> {
            if (lien == null || lien.isBlank()) {
                return;
            }
            if (!RESEAUX.contains(reseau)) {
                throw new ParametreInvalideException("reseauxSociaux", "Réseau inconnu : « " + reseau + " ».");
            }
            if (!lien.strip().startsWith("https://")) {
                throw new ParametreInvalideException("reseauxSociaux." + reseau, "Le lien doit commencer par https://.");
            }
            reseaux.put(reseau, lien.strip());
        });
        String email = nettoyer(s.email());
        return appliquer("coordonnees", version, true, ParametresSiteAdmin::coordonnees, p -> {
            p.setTelephone(nettoyer(s.telephone()));
            p.setWhatsapp(nettoyer(s.whatsapp()));
            p.setEmail(email == null ? null : email.toLowerCase());
            p.setAdresse(nettoyer(s.adresse()));
            p.setHoraires(nettoyer(s.horaires()));
            p.setLiensReseauxSociaux(reseaux);
        }, Map.of());
    }

    @Transactional
    public ParametresSiteAdmin modifierBoutiquePhysique(long version, BoutiquePhysique s) {
        if (s.active() && (vide(s.rue()) || vide(s.ville()) || vide(s.region()))) {
            throw new RegleMetierException("BOUTIQUE_ADRESSE_INCOMPLETE",
                    "Une boutique ouverte au public exige la rue, la ville et la région.");
        }
        if ((s.latitude() == null) != (s.longitude() == null)) {
            throw new RegleMetierException("COORDONNEES_INCOMPLETES", "Renseignez la latitude et la longitude, ou aucune des deux.");
        }
        if (s.latitude() != null && (s.latitude().abs().compareTo(BigDecimal.valueOf(90)) > 0
                || s.longitude().abs().compareTo(BigDecimal.valueOf(180)) > 0)) {
            throw new RegleMetierException("COORDONNEES_INVALIDES", "Latitude entre -90 et 90, longitude entre -180 et 180.");
        }
        for (HoraireOuverture h : s.horaires()) {
            if (!h.estValide()) {
                throw new RegleMetierException("HORAIRES_INVALIDES",
                        "Chaque plage d'horaires exige au moins un jour et une ouverture avant la fermeture (HH:mm).");
            }
        }
        return appliquer("boutique-physique", version, true, ParametresSiteAdmin::boutiquePhysique, p -> {
            p.setBoutiquePhysique(s.active());
            p.setBoutiqueRue(nettoyer(s.rue()));
            p.setBoutiqueVille(nettoyer(s.ville()));
            p.setBoutiqueRegion(nettoyer(s.region()));
            p.setBoutiqueCodePostal(nettoyer(s.codePostal()));
            p.setBoutiqueLatitude(s.latitude());
            p.setBoutiqueLongitude(s.longitude());
            p.setHorairesOuverture(new ArrayList<>(s.horaires()));
        }, Map.of());
    }

    @Transactional
    public ParametresSiteAdmin modifierRetours(long version, Retours s) {
        if (s.acceptes() && s.delaiJours() == null) {
            throw new RegleMetierException("DELAI_RETOUR_REQUIS", "Indiquez le délai de retour en jours.");
        }
        if (s.acceptes() && !s.enBoutique() && !s.parLivreur()) {
            throw new RegleMetierException("MODE_RETOUR_REQUIS", "Choisissez au moins un mode de retour : en boutique ou par livreur.");
        }
        return appliquer("retours", version, true, ParametresSiteAdmin::retours, p -> {
            p.setRetoursAcceptes(s.acceptes());
            p.setDelaiRetourJours(s.acceptes() ? s.delaiJours() : null);
            p.setFraisRetour(s.frais());
            p.setRetourEnBoutique(s.enBoutique());
            p.setRetourParLivreur(s.parLivreur());
        }, Map.of());
    }

    @Transactional
    public ParametresSiteAdmin modifierLivraison(long version, boolean confirmer, Livraison s) {
        Map<String, String> textes = Map.of("Le délai de livraison affiché", orVide(s.delaiAffiche()));
        return appliquer("livraison", version, confirmer, ParametresSiteAdmin::livraison,
                p -> p.setDelaiLivraison(nettoyer(s.delaiAffiche())), textes);
    }

    /** Réglages sensibles : la route exige la réauthentification TOTP. */
    @Transactional
    public ParametresSiteAdmin modifierPaiementLivraison(long version, PaiementLivraison s) {
        return appliquer("paiement-livraison", version, true, ParametresSiteAdmin::paiementLivraison, p -> {
            p.setPaiementLivraisonActif(s.actif());
            p.setPaiementLivraisonMontantMax(s.montantMax());
            p.setPaiementLivraisonMaxNonConfirmees(s.maxNonConfirmees());
            p.setPaiementLivraisonDelaiAnnulationHeures(s.delaiAnnulationHeures());
            p.setDelaiPaiementMobileMinutes(s.delaiPaiementMobileMinutes());
        }, Map.of());
    }

    /** Vente sur commande : la route exige la réauthentification TOTP. */
    @Transactional
    public ParametresSiteAdmin modifierSurCommande(long version, SurCommande s) {
        return appliquer("sur-commande", version, true, ParametresSiteAdmin::surCommande, p -> {
            p.setVenteSurCommandeActive(s.active());
            p.setSurCommandeAcomptePourcent(s.acomptePourcent());
            p.setSurCommandeQuantiteMax(s.quantiteMax());
            p.setSurCommandeDelaiVerificationHeures(s.delaiVerificationHeures());
            p.setSurCommandeDelaiAcompteHeures(s.delaiAcompteHeures());
            p.setSurCommandeDelaiAnnulationHeures(s.delaiAnnulationHeures());
        }, Map.of());
    }

    @Transactional
    public ParametresSiteAdmin modifierPromesses(long version, boolean confirmer, Promesses s) {
        Map<String, String> textes = new LinkedHashMap<>();
        textes.put("La barre supérieure", orVide(s.messageBarreSuperieure()));
        int rang = 1;
        for (ElementConfianceSaisi e : s.elementsConfiance()) {
            textes.put("L'élément " + rang + " du bandeau de confiance", orVide(e.titre()) + " " + orVide(e.texte()));
            rang++;
        }
        List<ElementConfiance> elements = s.elementsConfiance().stream()
                .filter(e -> !vide(e.titre()))
                .map(e -> new ElementConfiance(e.icone(), e.titre().strip(), nettoyer(e.texte())))
                .toList();
        return appliquer("promesses", version, confirmer, ParametresSiteAdmin::promesses, p -> {
            p.setMessageBarreSuperieure(nettoyer(s.messageBarreSuperieure()));
            p.setElementsConfiance(new ArrayList<>(elements));
        }, textes);
    }

    @Transactional
    public ParametresSiteAdmin modifierFicheProduit(long version, FicheProduit s) {
        return appliquer("fiche-produit", version, true, ParametresSiteAdmin::ficheProduit, p -> {
            p.setBoutonPrincipalFiche(s.boutonPrincipal());
            p.setQuantiteMaxParLigne(s.quantiteMaxParLigne());
            p.setAvisReservesAuxAcheteurs(s.avisReservesAuxAcheteurs());
            p.setSeuilMeilleuresVentes(s.seuilMeilleuresVentes());
        }, Map.of());
    }

    /** Identifiants publics : le format est validé (Bean Validation), ils sont stockés mais pas encore utilisés (phase 7). */
    @Transactional
    public ParametresSiteAdmin modifierSuivi(long version, Suivi s) {
        DevisePublicite avant = depot.lire().getDeviseMeta();
        ParametresSiteAdmin resultat = appliquer("suivi", version, true, ParametresSiteAdmin::suivi, p -> {
            p.setIdGoogleTagManager(nettoyer(s.idGoogleTagManager()));
            p.setIdGa4(nettoyer(s.idGa4()));
            p.setIdGoogleAds(nettoyer(s.idGoogleAds()));
            p.setLibelleConversionAchat(nettoyer(s.libelleConversionAchat()));
            p.setIdPixelMeta(nettoyer(s.idPixelMeta()));
            p.setCodeVerificationGoogle(nettoyer(s.codeVerificationGoogle()));
            p.setCodeVerificationMeta(nettoyer(s.codeVerificationMeta()));
            p.setNomConversionHorsLigne(nettoyer(s.nomConversionHorsLigne()));
            if (s.deviseMeta() != null) {
                p.setDeviseMeta(s.deviseMeta());
            }
            if (s.deviseGoogle() != null) {
                p.setDeviseGoogle(s.deviseGoogle());
            }
            if (s.delaiAlerteConversionsHeures() != null) {
                p.setDelaiAlerteConversionsHeures(s.delaiAlerteConversionsHeures());
            }
        }, Map.of());
        if (resultat.suivi().deviseMeta() != avant) {
            // La devise de secours sert aussi aux ventes que Meta a refusées avec l'ancienne
            relanceConversions.relancerAbandonnees();
        }
        return resultat;
    }

    // ---------------------------------------------------------------------------------------------------------
    // Messages de l'équipe (6b, alignés sur les autres réglages en 6f-1)
    // ---------------------------------------------------------------------------------------------------------

    private static final int DESTINATAIRES_MAX = 10;
    private static final java.util.regex.Pattern ADRESSE =
            java.util.regex.Pattern.compile("^[^\\s@,;]+@[^\\s@,;]+\\.[^\\s@,;]{2,}$");

    /** Message WhatsApp prérempli de l'écran de confirmation et destinataires de l'e-mail de nouvelle commande. */
    public record Messages(long version, String messageWhatsappConfirmation, List<String> emailsNouvellesCommandes) {
    }

    @Transactional(readOnly = true)
    public Messages lireMessages() {
        return messages(depot.lire());
    }

    /**
     * Même mécanique que les sections de {@link #lire()} : version lue (409 {@code MODIFICATION_CONCURRENTE}), avertissement
     * si le message promet un moyen de paiement inactif (409 {@code AVERTISSEMENT} tant que {@code confirmer} est faux),
     * journal de l'avant et de l'après.
     */
    @Transactional
    public Messages modifierMessages(long versionLue, boolean confirmer, String message, List<String> emails) {
        ParametresSite p = depot.lire();
        if (p.getVersion() != versionLue) {
            throw new ConflitException("MODIFICATION_CONCURRENTE",
                    "Les paramètres ont été modifiés par quelqu'un d'autre. Rechargez la page puis recommencez : rien n'a été écrasé.");
        }
        java.util.Set<String> adresses = new java.util.LinkedHashSet<>();
        for (String brute : emails == null ? List.<String>of() : emails) {
            String adresse = brute == null ? "" : brute.strip().toLowerCase(java.util.Locale.ROOT);
            if (adresse.isEmpty()) {
                continue;
            }
            if (!ADRESSE.matcher(adresse).matches()) {
                throw new RegleMetierException("EMAIL_INVALIDE", "Adresse e-mail invalide : " + adresse);
            }
            adresses.add(adresse);
        }
        if (adresses.size() > DESTINATAIRES_MAX) {
            throw new RegleMetierException("TROP_DE_DESTINATAIRES", "10 destinataires au plus.");
        }
        if (!confirmer) {
            List<String> avertissements = AvertissementsPaiement.detecter(
                    Map.of("Le message WhatsApp de confirmation", message), modes(p));
            if (!avertissements.isEmpty()) {
                throw new AvertissementRequisException(avertissements);
            }
        }
        Map<String, Object> avant = Map.of("messageWhatsappConfirmation", orVide(p.getMessageWhatsappConfirmation()),
                "destinataires", listerAdresses(p.getEmailsNouvellesCommandes()).size());
        p.setMessageWhatsappConfirmation(message.strip());
        p.setEmailsNouvellesCommandes(String.join(",", adresses));
        depot.saveAndFlush(p);
        journal.enregistrer("PARAMETRES_COMMANDES_MODIFIES", "ParametresSite", "messages", avant,
                Map.of("messageWhatsappConfirmation", message.strip(), "destinataires", adresses.size()));
        return messages(p);
    }

    /** Avertissements « moyen de paiement inactif » pour des textes libres (bannières…), selon les modes actifs maintenant. */
    @Transactional(readOnly = true)
    public List<String> avertissementsPaiement(Map<String, String> textes) {
        return AvertissementsPaiement.detecter(textes, modes(depot.lire()));
    }

    /** Adresses enregistrées (séparées par des virgules), sans blancs ni doublons. */
    public static List<String> listerAdresses(String valeur) {
        if (valeur == null || valeur.isBlank()) {
            return List.of();
        }
        return java.util.Arrays.stream(valeur.split(",")).map(String::strip).filter(a -> !a.isEmpty()).toList();
    }

    private static Messages messages(ParametresSite p) {
        return new Messages(p.getVersion(), p.getMessageWhatsappConfirmation(), listerAdresses(p.getEmailsNouvellesCommandes()));
    }

    // ---------------------------------------------------------------------------------------------------------
    // Mécanique commune
    // ---------------------------------------------------------------------------------------------------------

    private ParametresSiteAdmin appliquer(String section, long versionLue, boolean confirme,
                                          Function<ParametresSiteAdmin, Record> extracteur,
                                          Consumer<ParametresSite> modification, Map<String, String> textesLibres) {
        ParametresSite p = depot.lire();
        if (p.getVersion() != versionLue) {
            throw new ConflitException("MODIFICATION_CONCURRENTE",
                    "Les paramètres ont été modifiés par quelqu'un d'autre. Rechargez la page puis recommencez : rien n'a été écrasé.");
        }
        Map<String, Object> avant = enMap(extracteur.apply(depuis(p)));
        modification.accept(p);
        if (!confirme) {
            List<String> avertissements = AvertissementsPaiement.detecter(textesLibres, modes(p));
            if (!avertissements.isEmpty()) {
                throw new AvertissementRequisException(avertissements);
            }
        }
        depot.saveAndFlush(p);
        ParametresSiteAdmin apres = depuis(p);
        journal.enregistrer("PARAMETRES_" + section.toUpperCase().replace('-', '_') + "_MODIFIES", "ParametresSite", section,
                avant, enMap(extracteur.apply(apres)));
        evenements.publishEvent(new DonneesPubliquesModifiees("paramètres du site : " + section));
        return apres;
    }

    private ModesPaiementActifs modes(ParametresSite p) {
        var m = parametresService.modesPaiement(p);
        return new ModesPaiementActifs(m.mobileMoney(), m.carte(), m.livraison());
    }

    ParametresSiteAdmin depuis(ParametresSite p) {
        ModesPaiementActifs modes = modes(p);
        return new ParametresSiteAdmin(p.getVersion(), p.getDateModification(),
                new Identite(p.getNomSite(), p.getLogoUrl(), p.getLogoSombreUrl(), p.getFaviconUrl(), p.getImagePartageUrl()),
                new Coordonnees(p.getTelephone(), p.getWhatsapp(), p.getEmail(), p.getAdresse(), p.getHoraires(),
                        new LinkedHashMap<>(p.getLiensReseauxSociaux())),
                new BoutiquePhysique(p.isBoutiquePhysique(), p.getBoutiqueRue(), p.getBoutiqueVille(), p.getBoutiqueRegion(),
                        p.getBoutiqueCodePostal(), p.getBoutiqueLatitude(), p.getBoutiqueLongitude(),
                        List.copyOf(p.getHorairesOuverture())),
                new Retours(p.isRetoursAcceptes(), p.getDelaiRetourJours(), p.getFraisRetour(), p.isRetourEnBoutique(),
                        p.isRetourParLivreur()),
                new Livraison(p.getDelaiLivraison()),
                new PaiementLivraison(p.isPaiementLivraisonActif(), p.getPaiementLivraisonMontantMax(),
                        p.getPaiementLivraisonMaxNonConfirmees(), p.getPaiementLivraisonDelaiAnnulationHeures(),
                        p.getDelaiPaiementMobileMinutes()),
                new Promesses(p.getMessageBarreSuperieure(), p.getElementsConfiance().stream()
                        .map(e -> new ElementConfianceSaisi(e.icone(), e.titre(), e.texte())).toList()),
                new FicheProduit(p.getBoutonPrincipalFiche(), p.getQuantiteMaxParLigne(), p.isAvisReservesAuxAcheteurs(),
                        p.getSeuilMeilleuresVentes(), proprietesAccueil.seuilMeilleuresVentes()),
                new Suivi(p.getIdGoogleTagManager(), p.getIdGa4(), p.getIdGoogleAds(), p.getLibelleConversionAchat(),
                        p.getIdPixelMeta(), p.getCodeVerificationGoogle(), p.getCodeVerificationMeta(),
                        p.getNomConversionHorsLigne(), p.getDeviseMeta(), p.getDeviseGoogle(),
                        p.getDelaiAlerteConversionsHeures()),
                new SurCommande(p.isVenteSurCommandeActive(), p.getSurCommandeAcomptePourcent(),
                        p.getSurCommandeQuantiteMax(), p.getSurCommandeDelaiVerificationHeures(),
                        p.getSurCommandeDelaiAcompteHeures(), p.getSurCommandeDelaiAnnulationHeures(),
                        regleSurCommande.getObject().lire().encaissementPossible()),
                modes, preparation(p, modes));
    }

    /** Ce qui manque encore pour démarrer en production, du plus grave au moins grave. */
    private List<Point> preparation(ParametresSite p, ModesPaiementActifs modes) {
        List<Point> points = new ArrayList<>();
        List<String> manquantes = MentionsFactureService.manquantes(p);
        if (!manquantes.isEmpty()) {
            points.add(new Point("MENTIONS_LEGALES", "facturation", Gravite.BLOQUANT,
                    "Mentions légales des factures incomplètes : " + String.join(", ", manquantes)
                            + ". Le démarrage en production est refusé tant qu'elles sont vides."));
        }
        if (!modes.mobileMoney() && !modes.carte() && !modes.livraison()) {
            points.add(new Point("AUCUN_PAIEMENT", "paiement-livraison", Gravite.BLOQUANT,
                    "Aucun moyen de paiement n'est actif : les clients ne peuvent pas commander."));
        }
        if (zonesDepot.findByActifTrueOrderByTarifAsc().isEmpty()) {
            points.add(new Point("AUCUNE_ZONE", "zones", Gravite.BLOQUANT,
                    "Aucune zone de livraison active : la livraison à domicile est impossible."));
        }
        List<String> pagesLegales = pagesLegalesAReprendre();
        if (!pagesLegales.isEmpty()) {
            points.add(new Point("PAGES_LEGALES", "pages", Gravite.BLOQUANT,
                    "Pages légales à finaliser avant l'ouverture (absentes, non publiées, ou encore le modèle « "
                            + PageAdminService.MARQUEUR_JURISTE + " » / non marquées comme relues) : "
                            + String.join(", ", pagesLegales) + "."));
        }
        if (vide(p.getTelephone())) {
            points.add(new Point("TELEPHONE", "coordonnees", Gravite.RECOMMANDE, "Téléphone de la boutique non renseigné."));
        }
        if (vide(p.getWhatsapp())) {
            points.add(new Point("WHATSAPP", "coordonnees", Gravite.RECOMMANDE, "Numéro WhatsApp non renseigné."));
        }
        if (vide(p.getEmail())) {
            points.add(new Point("EMAIL", "coordonnees", Gravite.RECOMMANDE, "Adresse e-mail de contact non renseignée."));
        }
        if (vide(p.getAdresse()) && !p.isBoutiquePhysique()) {
            points.add(new Point("ADRESSE", "coordonnees", Gravite.RECOMMANDE, "Adresse de la boutique non renseignée."));
        }
        if (vide(p.getEmailsNouvellesCommandes())) {
            points.add(new Point("DESTINATAIRES", "messages", Gravite.RECOMMANDE,
                    "Aucun destinataire pour l'e-mail de nouvelle commande : l'équipe ne sera pas prévenue."));
        }
        if (vide(p.getLogoUrl())) {
            points.add(new Point("LOGO", "identite", Gravite.RECOMMANDE, "Logo non envoyé."));
        }
        if (vide(p.getFaviconUrl())) {
            points.add(new Point("FAVICON", "identite", Gravite.RECOMMANDE, "Favicon non envoyé."));
        }
        if (vide(p.getImagePartageUrl())) {
            points.add(new Point("IMAGE_PARTAGE", "identite", Gravite.RECOMMANDE,
                    "Image de partage non envoyée : les liens partagés sur les réseaux sociaux n'auront pas d'image."));
        }
        if (p.getFactureRegimeTva() == RegimeTva.NON_APPLICABLE) {
            points.add(new Point("REGIME_TVA", "facturation", Gravite.INFO,
                    "Régime de TVA : « TVA non applicable ». À confirmer avec le comptable avant la première vente."));
        }
        if (vide(p.getIdGoogleTagManager()) && vide(p.getIdGa4()) && vide(p.getIdPixelMeta())) {
            points.add(new Point("SUIVI", "suivi", Gravite.INFO,
                    "Identifiants de suivi publicitaire vides : ils sont stockés mais ne servent qu'à partir de la phase 7."));
        }
        if (!proprietesBoutique.indexationAutorisee()) {
            points.add(new Point("INDEXATION", "identite", Gravite.INFO,
                    "Le site n'est pas encore indexable par Google (réglage du serveur INDEXATION_AUTORISEE)."));
        }
        return points;
    }

    /**
     * Titres des pages légales (CGV, mentions légales, confidentialité, livraison, retours) qui ne sont pas prêtes : absente,
     * non publiée, encore marquée « à relire » ou portant toujours le bandeau du modèle. Une page qui a seulement des
     * « [À COMPLÉTER » n'est pas détectée ici : la publication demande déjà confirmation.
     */
    private List<String> pagesLegalesAReprendre() {
        return PageAdminService.pagesLegalesAReprendre(pagesDepot);
    }

    /** Valeurs d'une section sous forme de table, pour le journal (aucun secret dans ces sections). */
    static Map<String, Object> enMap(Record section) {
        Map<String, Object> valeurs = new LinkedHashMap<>();
        for (RecordComponent c : section.getClass().getRecordComponents()) {
            try {
                valeurs.put(c.getName(), c.getAccessor().invoke(section));
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("Lecture impossible de " + c.getName(), e);
            }
        }
        return valeurs;
    }

    private static boolean vide(String valeur) {
        return valeur == null || valeur.isBlank();
    }

    private static String nettoyer(String valeur) {
        return vide(valeur) ? null : valeur.strip();
    }

    private static String orVide(String valeur) {
        return valeur == null ? "" : valeur;
    }
}
