package sn.boutique.marketing.service.conversion;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import sn.boutique.commande.depot.CommandeDepot;
import sn.boutique.commande.modele.AttributionMarketing;
import sn.boutique.commande.modele.Commande;
import sn.boutique.commande.modele.LigneCommande;
import sn.boutique.commande.modele.PackCommande;
import sn.boutique.commande.modele.ModePaiement;
import sn.boutique.commande.modele.StatutCommande;
import sn.boutique.contenu.depot.ParametresSiteDepot;
import sn.boutique.marketing.modele.DevisePublicite;
import sn.boutique.marketing.service.HachageConversion;
import sn.boutique.noyau.config.ProprietesBoutique;
import tools.jackson.databind.ObjectMapper;

/**
 * Événements {@code Purchase} (commande) et {@code Lead} (demande de devis) envoyés à l'API Conversions de Meta
 * (ADR 0008 §10, ADR 0010, ADR 0019).
 * <p>
 * Deux temps, par une tâche périodique, pour ne rien perdre si l'application s'arrête :
 * <ol>
 *   <li><strong>inscription</strong> dans {@code journal_conversion} des ventes dues : paiement en ligne confirmé
 *       (passage à PAYEE) ou commande à la livraison LIVREE, avec consentement publicitaire ; la contrainte unique
 *       (plateforme, identifiant d'événement) rend l'inscription idempotente ;</li>
 *   <li><strong>envoi</strong> des lignes arrivées à échéance, réessais à délai croissant, abandon au refus
 *       définitif ou quand l'événement a plus de 7 jours (Meta rejetterait la requête).</li>
 * </ol>
 * {@code event_id = achat-{numero}} ou {@code devis-{reference}}, les mêmes que le pixel ; {@code event_time} = heure de la confirmation du
 * paiement ou de la livraison. Aucune donnée personnelle dans les journaux.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ConversionMetaService {

    /** Âge maximal accepté par Meta, avec une marge pour la durée de l'envoi. */
    static final Duration AGE_MAXIMAL = Duration.ofDays(7).minusHours(1);
    /** Délai avant l'essai suivant, selon le nombre d'essais déjà faits ; le dernier se répète. */
    static final List<Duration> DELAIS = List.of(Duration.ofMinutes(1), Duration.ofMinutes(5), Duration.ofMinutes(15),
            Duration.ofHours(1), Duration.ofHours(3), Duration.ofHours(6), Duration.ofHours(12), Duration.ofDays(1));
    static final int ESSAIS_MAX = 12;
    /** Pendant l'envoi, la ligne n'est pas reprise par un autre passage. */
    private static final Duration BAIL = Duration.ofMinutes(2);
    private static final int LOT = 50;
    private static final Pattern FORMAT_PIXEL = Pattern.compile("^[0-9]{10,20}$");

    private final JdbcClient jdbc;
    private final CommandeDepot commandes;
    private final ParametresSiteDepot parametres;
    private final ProprietesMetaCapi proprietes;
    private final ProprietesBoutique boutique;
    private final ClientApiConversionsMeta client;
    private final PlatformTransactionManager transactions;
    private final Clock horloge;
    private final ObjectMapper json;

    private record Preparation(String idPixel, Map<String, Object> evenement, Instant dateEvenement, String abandon) {
    }

    /** Ligne due : une commande (Purchase) ou une demande de devis (Lead) ; {@code numero} sert aux journaux. */
    private record Ligne(long id, Long commandeId, Long demandeId, String numero, int essais) {
    }

    @PostConstruct
    void signalerLeModeTest() {
        if (!proprietes.codeTest().isBlank()) {
            log.warn("API Conversions de Meta en MODE TEST (META_CAPI_CODE_TEST défini) : à retirer en production.");
        }
    }

    @Scheduled(fixedDelayString = "${boutique.meta-capi.intervalle:PT1M}",
            initialDelayString = "${boutique.meta-capi.delai-initial:PT1M}")
    public void traiter() {
        if (idPixelActif().isEmpty()) {
            return;
        }
        inscrireDues();
        envoyerDues();
    }

    /** L'envoi est possible : jeton présent et pixel configuré dans les paramètres du site. */
    private Optional<String> idPixelActif() {
        if (!proprietes.jetonPresent()) {
            return Optional.empty();
        }
        String id = transaction(() -> parametres.lire().getIdPixelMeta());
        return id != null && FORMAT_PIXEL.matcher(id).matches() ? Optional.of(id) : Optional.empty();
    }

    /** Inscrit les ventes de moins de 7 jours pas encore au journal. @return le nombre de lignes créées */
    public int inscrireDues() {
        Instant maintenant = horloge.instant();
        int leads = jdbc.sql("""
                        insert into journal_conversion
                               (demande_devis_id, plateforme, evenement, id_evenement, statut, nombre_tentatives,
                                date_creation, date_modification)
                        select d.id, 'META', 'Lead', 'devis-' || d.reference, 'EN_ATTENTE', 0, :maintenant, :maintenant
                          from demande_devis d
                         where d.consentement_publicitaire and d.date_creation >= :limite
                        on conflict (plateforme, id_evenement) do nothing
                        """)
                .param("maintenant", date(maintenant))
                .param("limite", date(maintenant.minus(AGE_MAXIMAL)))
                .update();
        return leads + jdbc.sql("""
                        insert into journal_conversion
                               (commande_id, plateforme, evenement, id_evenement, statut, nombre_tentatives,
                                date_creation, date_modification)
                        select c.id, 'META', 'Purchase', 'achat-' || c.numero, 'EN_ATTENTE', 0, :maintenant, :maintenant
                          from commande c
                         where c.consentement_publicitaire
                           and c.statut not in ('ANNULEE', 'REMBOURSEE')
                           and (select min(h.date_creation) from historique_statut_commande h
                                 where h.commande_id = c.id
                                   and h.nouveau_statut =
                                       case c.mode_paiement when 'A_LA_LIVRAISON' then 'LIVREE' when 'SUR_DEVIS' then 'CONFIRMEE' when 'ACOMPTE_SOLDE' then 'CONFIRMEE' when 'ECHELONNE' then 'CONFIRMEE' else 'PAYEE' end)
                               >= :limite
                        on conflict (plateforme, id_evenement) do nothing
                        """)
                .param("maintenant", date(maintenant))
                .param("limite", date(maintenant.minus(AGE_MAXIMAL)))
                .update();
    }

    /** Envoie les lignes arrivées à échéance. @return le nombre d'événements acceptés par Meta */
    public int envoyerDues() {
        Optional<String> idPixel = idPixelActif();
        if (idPixel.isEmpty()) {
            return 0;
        }
        List<Ligne> dues = jdbc.sql("""
                        select j.id, j.commande_id, j.demande_devis_id, coalesce(c.numero, d.reference), j.nombre_tentatives
                          from journal_conversion j
                          left join commande c on c.id = j.commande_id
                          left join demande_devis d on d.id = j.demande_devis_id
                         where j.plateforme = 'META' and j.statut in ('EN_ATTENTE', 'ECHOUEE')
                           and (j.prochaine_tentative is null or j.prochaine_tentative <= :maintenant)
                         order by j.id limit :lot
                        """)
                .param("maintenant", date(horloge.instant()))
                .param("lot", LOT)
                .query((rs, i) -> new Ligne(rs.getLong(1), rs.getObject(2, Long.class), rs.getObject(3, Long.class), rs.getString(4),
                        rs.getInt(5)))
                .list();
        int acceptes = 0;
        for (Ligne ligne : dues) {
            if (!reserver(ligne.id())) {
                continue;
            }
            try {
                if (envoyer(ligne, idPixel.get())) {
                    acceptes++;
                }
            } catch (RuntimeException e) {
                // Seul le type : le message pourrait contenir des données de la commande
                log.error("Conversion Meta de {} : erreur interne ({})", ligne.numero(),
                        e.getClass().getSimpleName());
                echec(ligne, true, "Erreur interne (" + e.getClass().getSimpleName() + ")");
            }
        }
        return acceptes;
    }

    private boolean reserver(long id) {
        Instant maintenant = horloge.instant();
        return jdbc.sql("""
                        update journal_conversion set prochaine_tentative = :bail, date_modification = :maintenant
                         where id = :id and statut in ('EN_ATTENTE', 'ECHOUEE')
                           and (prochaine_tentative is null or prochaine_tentative <= :maintenant)
                        """)
                .param("bail", date(maintenant.plus(BAIL)))
                .param("maintenant", date(maintenant))
                .param("id", id)
                .update() == 1;
    }

    private boolean envoyer(Ligne ligne, String idPixel) {
        Preparation preparation = transaction(() -> ligne.commandeId() != null ? preparer(ligne.commandeId(), idPixel)
                : preparerLead(ligne.demandeId(), idPixel));
        if (preparation.abandon() != null) {
            terminer(ligne.id(), "ABANDONNEE", preparation.abandon(), ligne.essais());
            return false;
        }
        ClientApiConversionsMeta.Resultat resultat = client.envoyer(preparation.idPixel(), preparation.evenement());
        if (resultat.succes()) {
            terminer(ligne.id(), "ENVOYEE", resultat.resume(), ligne.essais() + 1);
            log.info("Conversion Meta de {} envoyée", ligne.numero());
            return true;
        }
        echec(ligne, resultat.reessayable(), resultat.resume());
        return false;
    }

    private void echec(Ligne ligne, boolean reessayable, String resume) {
        int essais = ligne.essais() + 1;
        if (!reessayable || essais >= ESSAIS_MAX) {
            terminer(ligne.id(), "ABANDONNEE", resume, essais);
            log.warn("Conversion Meta de {} abandonnée après {} essai(s)", ligne.numero(), essais);
            return;
        }
        Instant maintenant = horloge.instant();
        Duration delai = DELAIS.get(Math.min(essais - 1, DELAIS.size() - 1));
        jdbc.sql("""
                        update journal_conversion set statut = 'ECHOUEE', reponse = :reponse, nombre_tentatives = :essais,
                               prochaine_tentative = :prochaine, date_modification = :maintenant where id = :id
                        """)
                .param("reponse", resume).param("essais", essais).param("prochaine", date(maintenant.plus(delai)))
                .param("maintenant", date(maintenant)).param("id", ligne.id()).update();
        log.warn("Conversion Meta de {} : essai {} en échec, nouvel essai dans {}", ligne.numero(), essais, delai);
    }

    private void terminer(long id, String statut, String resume, int essais) {
        jdbc.sql("""
                        update journal_conversion set statut = :statut, reponse = :reponse, nombre_tentatives = :essais,
                               prochaine_tentative = null, date_modification = :maintenant where id = :id
                        """)
                .param("statut", statut).param("reponse", resume).param("essais", essais)
                .param("maintenant", date(horloge.instant())).param("id", id).update();
    }

    /** Construit l'événement au moment de l'envoi : aucune donnée de client n'est copiée dans le journal. */
    private Preparation preparer(long commandeId, String idPixel) {
        Commande commande = commandes.findById(commandeId).orElseThrow();
        if (commande.getStatut() == StatutCommande.ANNULEE || commande.getStatut() == StatutCommande.REMBOURSEE) {
            return abandon("Commande annulée ou remboursée avant l'envoi");
        }
        if (!commande.getAttribution().isConsentementPublicitaire()) {
            return abandon("Pas de consentement publicitaire");
        }
        StatutCommande attendu = switch (commande.getModePaiement()) {
            case A_LA_LIVRAISON -> StatutCommande.LIVREE;
            // Un devis accepté n'est pas un achat : il le devient à la confirmation (acompte reçu)
            case SUR_DEVIS, ACOMPTE_SOLDE, ECHELONNE -> StatutCommande.CONFIRMEE;
            default -> StatutCommande.PAYEE;
        };
        Instant quand = commande.getHistorique().stream()
                .filter(h -> h.getNouveauStatut() == attendu)
                .map(h -> h.getDateCreation())
                .min(Instant::compareTo)
                .orElse(null);
        if (quand == null) {
            return abandon("Vente introuvable dans l'historique de la commande");
        }
        if (quand.isBefore(horloge.instant().minus(AGE_MAXIMAL))) {
            return abandon("Événement de plus de 7 jours : Meta le refuserait");
        }
        return new Preparation(idPixel, evenement(commande, quand, parametres.lire().getDeviseMeta()), quand, null);
    }

    private Preparation preparerLead(long demandeId, String idPixel) {
        return jdbc.sql("""
                        select reference, nom_client, telephone_client, email_client, ville, origine::text, date_creation,
                               consentement_publicitaire
                          from demande_devis where id = :i
                        """)
                .param("i", demandeId)
                .query((rs, i) -> {
                    if (!rs.getBoolean("consentement_publicitaire")) {
                        return abandon("Pas de consentement publicitaire");
                    }
                    Instant quand = rs.getObject("date_creation", OffsetDateTime.class).toInstant();
                    if (quand.isBefore(horloge.instant().minus(AGE_MAXIMAL))) {
                        return abandon("Événement de plus de 7 jours : Meta le refuserait");
                    }
                    String origine = rs.getString("origine");
                    AttributionMarketing attribution = origine == null ? new AttributionMarketing()
                            : json.readValue(origine, AttributionMarketing.class);
                    Map<String, Object> donneesClient = donneesClient(rs.getString("email_client"),
                            rs.getString("telephone_client"), rs.getString("nom_client"), rs.getString("ville"), null,
                            attribution);
                    Map<String, Object> evenement = enveloppe("Lead", quand, "devis-" + rs.getString("reference"),
                            donneesClient, "/demande-de-devis", Map.of("content_category", "devis"));
                    return new Preparation(idPixel, evenement, quand, null);
                })
                .single();
    }

    private static Preparation abandon(String motif) {
        return new Preparation(null, null, null, motif);
    }

    Map<String, Object> evenement(Commande commande, Instant quand, DevisePublicite devise) {
        Map<String, Object> donneesClient = donneesClient(commande.getEmailClient(), commande.getTelephoneClient(),
                commande.getNomClient(),
                commande.getAdresseLivraison() == null ? null : commande.getAdresseLivraison().getVille(),
                commande.getUtilisateur() == null ? null : commande.getUtilisateur().getId(), commande.getAttribution());

        List<String> skus = new ArrayList<>();
        List<Map<String, Object>> contenus = new ArrayList<>();
        // type-ligne: produit — content_ids ne contient que des SKU des flux ; la valeur couvre tout
        // packs: regroupes — un pack est un seul article (son SKU), jamais ses composants
        for (LigneCommande ligne : commande.lignesProduit()) {
            if (ligne.getPackCommande() != null) {
                continue;
            }
            skus.add(ligne.getSku());
            contenus.add(Map.of("id", ligne.getSku(), "quantity", ligne.getQuantite(),
                    "item_price", devise.convertir(ligne.getPrixUnitaire())));
        }
        for (PackCommande pack : commande.getPacks()) {
            skus.add(pack.getSku());
            contenus.add(Map.of("id", pack.getSku(), "quantity", pack.getQuantite(),
                    "item_price", devise.convertir(pack.getPrixUnitaire())));
        }
        Map<String, Object> donnees = new LinkedHashMap<>();
        donnees.put("currency", devise.name());
        donnees.put("value", devise.convertir(commande.getTotal()));
        donnees.put("order_id", commande.getNumero());
        donnees.put("content_type", "product");
        donnees.put("content_ids", skus);
        donnees.put("contents", contenus);

        // Jamais l'adresse de suivi : elle porte un jeton
        return enveloppe("Purchase", quand, "achat-" + commande.getNumero(), donneesClient, "/commande", donnees);
    }

    private static Map<String, Object> donneesClient(String email, String telephone, String nom, String ville, Long idClient,
                                                     AttributionMarketing attribution) {
        Map<String, Object> donnees = new LinkedHashMap<>();
        empreinte(donnees, "em", HachageConversion.emailMeta(email));
        empreinte(donnees, "ph", HachageConversion.telephoneMeta(telephone));
        String nomComplet = nom == null ? "" : nom.strip();
        int espace = nomComplet.indexOf(' ');
        empreinte(donnees, "fn", HachageConversion.nomPropre(espace < 0 ? nomComplet : nomComplet.substring(0, espace)));
        empreinte(donnees, "ln", HachageConversion.nomPropre(espace < 0 ? null : nomComplet.substring(espace + 1)));
        empreinte(donnees, "ct", HachageConversion.villeMeta(ville));
        empreinte(donnees, "country", Optional.of("sn"));
        if (idClient != null) {
            empreinte(donnees, "external_id", Optional.of("client-" + idClient));
        }
        // Jamais hachés
        brut(donnees, "client_ip_address", attribution.getAdresseIp());
        brut(donnees, "client_user_agent", attribution.getUserAgent());
        brut(donnees, "fbp", attribution.getFbp());
        brut(donnees, "fbc", attribution.getFbc());
        return donnees;
    }

    private Map<String, Object> enveloppe(String nom, Instant quand, String idEvenement, Map<String, Object> donneesClient,
                                          String page, Map<String, Object> donnees) {
        Map<String, Object> evenement = new LinkedHashMap<>();
        evenement.put("event_name", nom);
        evenement.put("event_time", quand.getEpochSecond());
        evenement.put("event_id", idEvenement);
        // « website » exige l'agent du navigateur ; sans lui, l'événement est déclaré comme produit par le système
        boolean duSite = donneesClient.containsKey("client_user_agent");
        evenement.put("action_source", duSite ? "website" : "system_generated");
        if (duSite) {
            evenement.put("event_source_url", boutique.urlSiteSansBarre() + page);
        }
        evenement.put("user_data", donneesClient);
        evenement.put("custom_data", donnees);
        return evenement;
    }

    private static void empreinte(Map<String, Object> donnees, String cle, Optional<String> valeurNormalisee) {
        valeurNormalisee.map(HachageConversion::sha256).ifPresent(e -> donnees.put(cle, List.of(e)));
    }

    private static void brut(Map<String, Object> donnees, String cle, String valeur) {
        if (valeur != null && !valeur.isBlank()) {
            donnees.put(cle, valeur);
        }
    }

    private <T> T transaction(java.util.function.Supplier<T> travail) {
        TransactionTemplate modele = new TransactionTemplate(transactions);
        modele.setReadOnly(true);
        return modele.execute(etat -> travail.get());
    }

    private static OffsetDateTime date(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
