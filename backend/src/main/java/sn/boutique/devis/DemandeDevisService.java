package sn.boutique.devis;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.Year;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.commande.dto.CreationCommandeRequete.AttributionRequete;
import sn.boutique.commande.modele.AttributionMarketing;
import sn.boutique.commande.service.FabriqueAttribution;
import sn.boutique.authentification.securite.GenerateurJetons;
import sn.boutique.media.ProprietesMedias;
import sn.boutique.media.StockageMedia;
import sn.boutique.noyau.erreur.ConflitException;
import sn.boutique.noyau.erreur.RegleMetierException;
import sn.boutique.noyau.erreur.RessourceIntrouvableException;
import sn.boutique.noyau.limitation.CleReseau;
import sn.boutique.noyau.limitation.LimiteurDebit;
import sn.boutique.noyau.limitation.ProprietesLimitation.Regle;
import sn.boutique.noyau.telephone.TelephoneSenegal;
import sn.boutique.noyau.telephone.TelephoneSenegalais;
import tools.jackson.databind.ObjectMapper;

/**
 * Demandes de devis : formulaire public (champ piège, limites par IP et par téléphone), photos du local envoyées
 * directement au stockage en accès privé, liste et fiche pour l'équipe.
 */
@Service
@RequiredArgsConstructor
public class DemandeDevisService {

    public static final int PHOTOS_MAXIMUM = 6;
    private static final Duration DELAI_PHOTOS = Duration.ofHours(24);
    private static final Duration DUREE_ADRESSE = Duration.ofMinutes(15);
    private static final Regle LIMITE_IP = new Regle(5, Duration.ofHours(1));
    private static final Regle LIMITE_TELEPHONE = new Regle(3, Duration.ofDays(1));
    private static final String ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";

    public enum TypeProjet {
        CHAMBRE_FROIDE, CLIMATISATION, EQUIPEMENT, AUTRE
    }

    public enum Temperature {
        POSITIVE, NEGATIVE
    }

    public record Creation(
            @NotNull TypeProjet typeProjet,
            Long produitId,
            @Min(1) @Max(100_000) Integer longueurCm,
            @Min(1) @Max(100_000) Integer largeurCm,
            @Min(1) @Max(100_000) Integer hauteurCm,
            @Min(1) @Max(100_000) Integer volumeM3,
            Temperature temperature,
            @Min(-80) @Max(60) Integer temperatureDegres,
            @Size(max = 200) String usage,
            @NotNull Long zoneId,
            @Size(max = 80) String ville,
            @Size(max = 80) String quartier,
            @Size(max = 255) String adresse,
            @Size(max = 100) String delaiSouhaite,
            @Size(max = 2000) String message,
            @NotBlank @Size(max = 120) String nom,
            @NotBlank @TelephoneSenegalais String telephone,
            @Email @Size(max = 254) String email,
            @Valid AttributionRequete attribution,
            /** Champ piège : invisible pour une personne, rempli par les robots. */
            @Size(max = 200) String siteWeb) {
    }

    /** @param jetonPhotos à renvoyer pour joindre des photos pendant 24 h ; absent si la demande a été ignorée */
    public record Recue(String reference, String jetonPhotos) {
    }

    public record Resume(long id, String reference, String statut, String typeProjet, String nom, String telephone,
                         String zone, Instant date, int photos) {
    }

    public record Photo(UUID cle, String url) {
    }

    public record Fiche(long id, String reference, String statut, String typeProjet, String produit, Integer longueurCm,
                        Integer largeurCm, Integer hauteurCm, Integer volumeM3, String temperature, Integer temperatureDegres,
                        String usage, Long zoneId, String zone, String ville, String quartier, String adresse,
                        String delaiSouhaite, String message, String nom, String telephone, String email, Instant date,
                        List<Photo> photos) {
    }

    /** Écrit après l'enregistrement : accusé de réception au client et avis à l'équipe. */
    public record DemandeRecue(long demandeId) {
    }

    private final JdbcClient jdbc;
    private final StockageMedia stockage;
    private final ProprietesMedias medias;
    private final LimiteurDebit limiteur;
    private final FabriqueAttribution attributions;
    private final ObjectMapper json;
    private final ApplicationEventPublisher evenements;
    private final Clock horloge;

    @Transactional
    public Recue creer(Creation c, String adresseIp, String agent) {
        limiteur.verifier("devis-ip", LIMITE_IP, CleReseau.de(adresseIp));
        // Un robot reçoit la même réponse qu'une personne, et rien n'est enregistré
        if (c.siteWeb() != null && !c.siteWeb().isBlank()) {
            return new Recue(reference(), null);
        }
        String telephone = TelephoneSenegal.normaliserOuEchouer(c.telephone());
        limiteur.verifier("devis-telephone", LIMITE_TELEPHONE, GenerateurJetons.empreinte(telephone));
        if (jdbc.sql("select count(*) from zone_livraison where id = :z").param("z", c.zoneId()).query(Long.class).single() == 0) {
            throw new RegleMetierException("ZONE_INCONNUE", "Choisissez votre zone dans la liste.");
        }
        String reference = reference();
        String jeton = GenerateurJetons.generer();
        AttributionMarketing origine = attributions.construire(c.attribution(), adresseIp, agent);
        long id = jdbc.sql("""
                        insert into demande_devis (reference, type_projet, produit_id, longueur_cm, largeur_cm, hauteur_cm,
                            volume_m3, temperature, temperature_degres, usage_stockage, zone_id, ville, quartier, adresse_ligne,
                            delai_souhaite, message, nom_client, telephone_client, email_client, jeton_photos_empreinte,
                            consentement_publicitaire, origine, date_creation, date_modification)
                        values (:ref, :type, (select id from produit where id = :produit and actif), :lon, :lar, :hau, :vol,
                            :temp, :degres, :usage, :zone, :ville, :quartier, :adresse, :delai, :message, :nom, :tel, :email,
                            :jeton, :consentement, cast(:origine as jsonb), :d, :d)
                        returning id
                        """)
                .param("ref", reference).param("type", c.typeProjet().name()).param("produit", c.produitId())
                .param("lon", c.longueurCm()).param("lar", c.largeurCm()).param("hau", c.hauteurCm()).param("vol", c.volumeM3())
                .param("temp", c.temperature() == null ? null : c.temperature().name()).param("degres", c.temperatureDegres())
                .param("usage", net(c.usage())).param("zone", c.zoneId()).param("ville", net(c.ville()))
                .param("quartier", net(c.quartier())).param("adresse", net(c.adresse())).param("delai", net(c.delaiSouhaite()))
                .param("message", net(c.message())).param("nom", c.nom().strip()).param("tel", telephone)
                .param("email", net(c.email())).param("jeton", GenerateurJetons.empreinte(jeton))
                .param("consentement", origine.isConsentementPublicitaire()).param("origine", json.writeValueAsString(origine))
                .param("d", maintenant())
                .query(Long.class).single();
        evenements.publishEvent(new DemandeRecue(id));
        return new Recue(reference, jeton);
    }

    // ------------------------------------------------------------------------------------------ photos

    @Transactional
    public StockageMedia.SignatureEnvoi preparerPhoto(String reference, String jeton, UUID cle) {
        long demande = demandeOuverte(reference, jeton);
        long autres = jdbc.sql("select count(*) from photo_demande_devis where demande_id = :d and cle <> :c")
                .param("d", demande).param("c", cle).query(Long.class).single();
        if (autres >= PHOTOS_MAXIMUM) {
            throw new RegleMetierException("TROP_DE_PHOTOS", "Six photos au maximum.");
        }
        String idPublic = medias.dossierRacine() + "/devis/" + demande + "/" + cle;
        jdbc.sql("insert into photo_demande_devis (cle, demande_id, id_public, date_creation) values (:c, :d, :p, :m) "
                        + "on conflict (cle) do nothing")
                .param("c", cle).param("d", demande).param("p", idPublic).param("m", maintenant()).update();
        // La clé d'une autre demande ne s'utilise pas ici
        String enregistre = idPublic(demande, cle);
        return stockage.signerEnvoiPhotoPrivee(enregistre, horloge.instant());
    }

    @Transactional
    public void confirmerPhoto(String reference, String jeton, UUID cle) {
        long demande = demandeOuverte(reference, jeton);
        var media = stockage.lirePhotoPrivee(idPublic(demande, cle))
                .orElseThrow(() -> new ConflitException("PHOTO_ABSENTE", "La photo n'est pas arrivée : renvoyez-la."));
        jdbc.sql("update photo_demande_devis set version_media = :v, format = :f, octets = :o, date_envoi = :d where cle = :c")
                .param("v", media.version()).param("f", media.format()).param("o", media.octets()).param("d", maintenant())
                .param("c", cle).update();
    }

    private String idPublic(long demande, UUID cle) {
        return jdbc.sql("select id_public from photo_demande_devis where cle = :c and demande_id = :d")
                .param("c", cle).param("d", demande).query(String.class).optional()
                .orElseThrow(() -> new RessourceIntrouvableException("Photo", cle));
    }

    private long demandeOuverte(String reference, String jeton) {
        return jdbc.sql("""
                        select id from demande_devis
                         where reference = :r and jeton_photos_empreinte = :j and date_creation > :limite
                        """)
                .param("r", reference).param("j", GenerateurJetons.empreinte(jeton == null ? "" : jeton))
                .param("limite", OffsetDateTime.ofInstant(horloge.instant().minus(DELAI_PHOTOS), ZoneOffset.UTC))
                .query(Long.class).optional()
                .orElseThrow(() -> new RessourceIntrouvableException("Demande de devis", reference));
    }

    // ------------------------------------------------------------------------------------------ équipe

    @Transactional(readOnly = true)
    public List<Resume> lister(String statut) {
        return jdbc.sql("""
                        select d.id, d.reference, d.statut, d.type_projet, d.nom_client, d.telephone_client, z.nom, d.date_creation,
                               (select count(*) from photo_demande_devis p where p.demande_id = d.id and p.date_envoi is not null)
                          from demande_devis d left join zone_livraison z on z.id = d.zone_id
                         where cast(:s as varchar) is null or d.statut = :s
                         order by d.date_creation desc limit 200
                        """)
                .param("s", statut == null || statut.isBlank() ? null : statut)
                .query((rs, i) -> new Resume(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                        rs.getString(6), rs.getString(7), instant(rs, 8), rs.getInt(9)))
                .list();
    }

    @Transactional(readOnly = true)
    public Fiche fiche(long id) {
        List<Photo> photos = jdbc.sql("""
                        select cle, id_public, version_media, format, octets from photo_demande_devis
                         where demande_id = :d and date_envoi is not null order by date_creation
                        """)
                .param("d", id)
                .query((rs, i) -> new Photo(rs.getObject(1, UUID.class), stockage.urlPhotoPrivee(
                        new StockageMedia.MediaStocke(rs.getString(2), rs.getLong(3), rs.getString(4), null, null, rs.getLong(5)),
                        horloge.instant().plus(DUREE_ADRESSE))))
                .list();
        return jdbc.sql("""
                        select d.*, z.nom as zone_nom, p.nom as produit_nom
                          from demande_devis d
                          left join zone_livraison z on z.id = d.zone_id
                          left join produit p on p.id = d.produit_id
                         where d.id = :i
                        """)
                .param("i", id)
                .query((rs, i) -> new Fiche(rs.getLong("id"), rs.getString("reference"), rs.getString("statut"),
                        rs.getString("type_projet"), rs.getString("produit_nom"), entier(rs, "longueur_cm"), entier(rs, "largeur_cm"),
                        entier(rs, "hauteur_cm"), entier(rs, "volume_m3"), rs.getString("temperature"),
                        entier(rs, "temperature_degres"), rs.getString("usage_stockage"), rs.getObject("zone_id", Long.class),
                        rs.getString("zone_nom"), rs.getString("ville"), rs.getString("quartier"), rs.getString("adresse_ligne"),
                        rs.getString("delai_souhaite"), rs.getString("message"), rs.getString("nom_client"),
                        rs.getString("telephone_client"), rs.getString("email_client"),
                        rs.getObject("date_creation", OffsetDateTime.class).toInstant(), photos))
                .optional().orElseThrow(() -> new RessourceIntrouvableException("Demande de devis", id));
    }

    @Transactional
    public void clore(long id) {
        if (jdbc.sql("update demande_devis set statut = 'CLOSE', date_modification = :d where id = :i")
                .param("d", maintenant()).param("i", id).update() == 0) {
            throw new RessourceIntrouvableException("Demande de devis", id);
        }
    }

    private static Integer entier(ResultSet rs, String colonne) throws SQLException {
        return rs.getObject(colonne, Integer.class);
    }

    private static Instant instant(ResultSet rs, int colonne) throws SQLException {
        return rs.getObject(colonne, OffsetDateTime.class).toInstant();
    }

    private String reference() {
        StringBuilder r = new StringBuilder("D").append(Year.now(horloge.withZone(ZoneOffset.UTC)).getValue() % 100).append('-');
        var alea = new java.security.SecureRandom();
        for (int i = 0; i < 6; i++) {
            r.append(ALPHABET.charAt(alea.nextInt(ALPHABET.length())));
        }
        return r.toString();
    }

    private static String net(String valeur) {
        return valeur == null || valeur.isBlank() ? null : valeur.strip();
    }

    private OffsetDateTime maintenant() {
        return OffsetDateTime.ofInstant(horloge.instant(), ZoneOffset.UTC);
    }
}
