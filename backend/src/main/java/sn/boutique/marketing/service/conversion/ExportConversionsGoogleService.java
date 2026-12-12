package sn.boutique.marketing.service.conversion;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.contenu.depot.ParametresSiteDepot;
import sn.boutique.contenu.modele.ParametresSite;
import sn.boutique.marketing.modele.DevisePublicite;
import sn.boutique.noyau.erreur.ParametreInvalideException;
import sn.boutique.noyau.erreur.RegleMetierException;

/**
 * Fichier d'import manuel des conversions dans Google Ads (Objectifs, Conversions, Importations), par identifiant de
 * clic : les ventes <strong>à la livraison</strong> livrées et les commandes <strong>sur devis</strong> confirmées
 * (acompte reçu), que le navigateur n'envoie pas. Les paiements en ligne n'y sont pas (la balise Google les compte déjà :
 * ils seraient comptés deux fois).
 * <p>
 * Un clic venu d'un appareil Apple porte un {@code gbraid} ou un {@code wbraid} à la place du gclid : les colonnes
 * {@code GBRAID} et {@code WBRAID} ne sont ajoutées que si une vente de la période en a besoin (leur nom n'est pas
 * documenté par Google pour l'import par fichier : à vérifier au premier import réel, ADR 0019).
 * <p>
 * Colonnes et formats selon l'aide Google Ads « Import conversions from ad clicks » (ADR 0010) : ligne
 * {@code Parameters:TimeZone=Africa/Dakar}, puis l'en-tête, dates {@code yyyy-MM-dd HH:mm:ss}. Seulement les
 * commandes avec consentement publicitaire, dont le clic a moins de 90 jours (Google ne garde pas le gclid au-delà).
 */
@Service
@RequiredArgsConstructor
public class ExportConversionsGoogleService {

    static final ZoneId FUSEAU = ZoneId.of("Africa/Dakar");
    static final String EN_TETE = "Google Click ID,Conversion Name,Conversion Time,Conversion Value,"
            + "Conversion Currency,Order ID,Ad User Data,Ad Personalization";
    private static final Duration AGE_MAXIMAL_CLIC = Duration.ofDays(90);
    private static final int PERIODE_MAX_JOURS = 92;
    private static final DateTimeFormatter FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final Pattern GCLID = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9_.-]{0,254}$");

    public record Export(byte[] octets, String nomFichier, int lignes) {
    }

    private record Vente(String gclid, String gbraid, String wbraid, OffsetDateTime quand, long total, String numero) {
    }

    private final JdbcClient jdbc;
    private final ParametresSiteDepot parametres;
    private final Clock horloge;

    @Transactional(readOnly = true)
    public Export exporter(LocalDate du, LocalDate au) {
        if (du == null || au == null || au.isBefore(du) || du.plusDays(PERIODE_MAX_JOURS).isBefore(au)) {
            throw new ParametreInvalideException("periode", "Indiquez une période de 92 jours au plus.");
        }
        ParametresSite reglages = parametres.lire();
        String nom = reglages.getNomConversionHorsLigne();
        DevisePublicite devise = reglages.getDeviseGoogle();
        if (nom == null || nom.isBlank()) {
            throw new RegleMetierException("NOM_CONVERSION_MANQUANT", "Indiquez d'abord le nom de la conversion hors ligne dans "
                    + "Paramètres, Suivi publicitaire (exactement comme dans Google Ads).");
        }
        List<Vente> ventes = jdbc.sql("""
                        select c.gclid, c.gbraid, c.wbraid, v.quand, c.total, c.numero
                          from commande c
                          join lateral (select min(h.date_creation) as quand from historique_statut_commande h
                                         where h.commande_id = c.id and h.nouveau_statut =
                                             case when c.mode_paiement in ('SUR_DEVIS', 'ACOMPTE_SOLDE', 'ECHELONNE') then 'CONFIRMEE' else 'LIVREE' end) v on true
                         where c.mode_paiement in ('A_LA_LIVRAISON', 'SUR_DEVIS', 'ACOMPTE_SOLDE', 'ECHELONNE') and c.consentement_publicitaire
                           and coalesce(c.gclid, c.gbraid, c.wbraid) is not null and c.statut not in ('ANNULEE', 'REMBOURSEE')
                           and v.quand >= :debut and v.quand < :fin
                           -- l'âge du clic : la commande sur devis naît bien après lui, sa demande fait foi
                           and coalesce((select min(d.date_creation) from devis q join demande_devis d on d.id = q.demande_id
                                          where q.commande_id = c.id), c.date_creation) >= :limite
                         order by v.quand, c.id
                        """)
                .param("debut", du.atStartOfDay(FUSEAU).toOffsetDateTime())
                .param("fin", au.plusDays(1).atStartOfDay(FUSEAU).toOffsetDateTime())
                .param("limite", OffsetDateTime.ofInstant(horloge.instant().minus(AGE_MAXIMAL_CLIC), ZoneOffset.UTC))
                .query((rs, i) -> new Vente(rs.getString(1), rs.getString(2), rs.getString(3),
                        rs.getObject(4, OffsetDateTime.class), rs.getLong(5), rs.getString(6)))
                .list();
        // L'identifiant vient du navigateur : une forme inattendue (formule de tableur, séparateur) est écartée.
        // Un seul identifiant par ligne, le gclid d'abord.
        ventes = ventes.stream()
                .map(v -> propre(v.gclid()) != null
                        ? new Vente(v.gclid(), null, null, v.quand(), v.total(), v.numero())
                        : new Vente(null, propre(v.gbraid()), propre(v.gbraid()) != null ? null : propre(v.wbraid()),
                                v.quand(), v.total(), v.numero()))
                .filter(v -> v.gclid() != null || v.gbraid() != null || v.wbraid() != null)
                .toList();
        boolean sansGclid = ventes.stream().anyMatch(v -> v.gclid() == null);
        StringBuilder csv = new StringBuilder("Parameters:TimeZone=").append(FUSEAU.getId()).append("\r\n")
                .append(EN_TETE).append(sansGclid ? ",GBRAID,WBRAID" : "").append("\r\n");
        for (Vente vente : ventes) {
            csv.append(vide(vente.gclid())).append(',')
                    .append(cellule(nom.strip())).append(',')
                    .append(FORMAT.format(vente.quand().atZoneSameInstant(FUSEAU))).append(',')
                    .append(devise.convertir(vente.total())).append(',').append(devise.name()).append(',')
                    .append(vente.numero()).append(",Granted,Granted");
            if (sansGclid) {
                csv.append(',').append(vide(vente.gbraid())).append(',').append(vide(vente.wbraid()));
            }
            csv.append("\r\n");
        }
        int lignes = ventes.size();
        return new Export(csv.toString().getBytes(StandardCharsets.UTF_8),
                "conversions-google-ads-" + du + "-" + au + ".csv", lignes);
    }

    private static String propre(String identifiant) {
        return identifiant != null && GCLID.matcher(identifiant).matches() ? identifiant : null;
    }

    private static String vide(String valeur) {
        return valeur == null ? "" : valeur;
    }

    private static String cellule(String texte) {
        return texte.contains(",") || texte.contains("\"") ? "\"" + texte.replace("\"", "\"\"") + "\"" : texte;
    }
}
