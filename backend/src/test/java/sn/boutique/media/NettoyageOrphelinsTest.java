package sn.boutique.media;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import sn.boutique.TestcontainersConfiguration;
import sn.boutique.media.NettoyageOrphelins.Etat;
import sn.boutique.media.NettoyageOrphelins.Rapport;
import sn.boutique.media.StockageMedia.TypeRessource;
import sn.boutique.support.FauxStockageMedia;
import sn.boutique.support.HorlogeReglable;

/** Nettoyage du stockage : essai à blanc, délai de grâce, dossier de l'environnement, fichiers cités épargnés. */
@SpringBootTest
@Import({TestcontainersConfiguration.class, HorlogeReglable.Configuration.class})
class NettoyageOrphelinsTest {

    /** Dossier des tests : boutique.medias.dossier-racine d'application.yml. */
    private static final String RACINE = "dev/electromenager/";

    @Autowired
    NettoyageOrphelins nettoyage;
    @Autowired
    NettoyageStockage suppression;
    @Autowired
    FauxStockageMedia stockage;
    @Autowired
    MediaOrphelinDepot orphelins;
    @Autowired
    SignatureEnvoiVideoDepot signatures;
    @Autowired
    HorlogeReglable horloge;
    @Autowired
    JdbcClient jdbc;

    private final String marque = UUID.randomUUID().toString().substring(0, 8);

    @BeforeEach
    void stockageVide() {
        horloge.reinitialiser();
        stockage.reinitialiser();
        orphelins.deleteAll();
    }

    @AfterEach
    void nettoyer() {
        stockage.reinitialiser();
        orphelins.deleteAll();
        jdbc.sql("delete from signature_envoi_video where id_public like :motif").param("motif", "%" + marque).update();
    }

    private String envoyer(String chemin) {
        String id = chemin + "-" + marque;
        stockage.envoyerImageDistante("https://exemple.test/a.jpg", id);
        return id;
    }

    private static Etat etat(Rapport rapport, String id) {
        return rapport.lignes().stream().filter(l -> l.idPublic().equals(id)).map(NettoyageOrphelins.Ligne::etat)
                .findFirst().orElse(null);
    }

    /** Cité par son URL seulement, dans une colonne que le nettoyage ne connaît pas par son nom. */
    private void citerParUrl(String id) {
        jdbc.sql("update parametres_site set logo_url = :url")
                .param("url", "https://res.cloudinary.test/faux/image/upload/fl_sanitize/v1/" + id + ".svg").update();
    }

    @Test
    void unOrphelinNEstSupprimeQueSurDemandeEtApresLeDelaiDeGrace() {
        String cite = envoyer(RACINE + "site/logo");
        String orphelin = envoyer(RACINE + "bannieres/jamais-rattachee");
        citerParUrl(cite);

        Rapport premier = nettoyage.executer(true);
        assertThat(etat(premier, orphelin)).as("repéré aujourd'hui, même en mode réel").isEqualTo(Etat.EN_ATTENTE);
        assertThat(etat(premier, cite)).isNull();

        horloge.avancer(Duration.ofDays(6));
        assertThat(etat(nettoyage.executer(true), orphelin)).isEqualTo(Etat.EN_ATTENTE);

        horloge.avancer(Duration.ofDays(2));
        Rapport essai = nettoyage.executer(false);
        assertThat(etat(essai, orphelin)).isEqualTo(Etat.SUPPRIMABLE);
        assertThat(stockage.suppressions()).as("essai à blanc : aucune suppression").isEmpty();

        assertThat(etat(nettoyage.executer(true), orphelin)).isEqualTo(Etat.SUPPRIME);
        assertThat(stockage.suppressions()).containsExactly(orphelin);
        assertThat(stockage.contient(cite)).isTrue();
        assertThat(orphelins.findByIdPublic(orphelin)).isEmpty();
    }

    @Test
    void unFichierDeNouveauCiteSortDeLaListeEtLeDelaiRepart() {
        String autre = envoyer(RACINE + "site/autre");
        String id = envoyer(RACINE + "site/image");
        citerParUrl(autre);
        nettoyage.executer(false);

        horloge.avancer(Duration.ofDays(8));
        citerParUrl(id);
        assertThat(etat(nettoyage.executer(true), id)).isNull();
        assertThat(orphelins.findByIdPublic(id)).isEmpty();
        assertThat(stockage.contient(id)).isTrue();

        citerParUrl(autre);
        assertThat(etat(nettoyage.executer(true), id)).as("de nouveau détaché : nouveau délai").isEqualTo(Etat.EN_ATTENTE);
    }

    @Test
    void rienNEstToucheHorsDuDossierDeLEnvironnement() {
        String cite = envoyer(RACINE + "site/logo");
        citerParUrl(cite);
        String production = envoyer("boutique/produits/de-la-production");
        String preproduction = envoyer("preprod/electromenager/produits/de-la-preproduction");
        String voisin = envoyer("dev/electromenager-bis/produits/voisin");
        // Base recopiée d'un autre environnement : une entrée désigne son dossier
        orphelins.save(new MediaOrphelin(production, TypeRessource.IMAGE, "base recopiée"));

        nettoyage.executer(false);
        horloge.avancer(Duration.ofDays(30));
        Rapport rapport = nettoyage.executer(true);

        assertThat(rapport.horsDossier()).isEqualTo(1);
        assertThat(rapport.lignes()).extracting(NettoyageOrphelins.Ligne::idPublic)
                .doesNotContain(production, preproduction, voisin);
        // La suppression immédiate (média retiré dans l'administration) respecte la même limite
        assertThat(suppression.supprimer(production, TypeRessource.IMAGE, "essai")).isFalse();
        assertThat(stockage.suppressions()).doesNotContain(production, preproduction, voisin);
    }

    @Test
    void uneVideoDontLEnvoiEstEncorePossibleEstIgnoree() {
        String cite = envoyer(RACINE + "site/logo");
        citerParUrl(cite);
        String video = RACINE + "videos/en-cours-" + marque;
        stockage.simulerEnvoiVideo(video, "mp4", 5_000);
        Instant expiration = horloge.instant().plus(Duration.ofMinutes(50));
        signatures.save(new SignatureEnvoiVideo(1L, video, expiration));

        assertThat(etat(nettoyage.executer(false), video)).isNull();

        horloge.avancer(Duration.ofDays(2));
        assertThat(etat(nettoyage.executer(false), video)).isEqualTo(Etat.EN_ATTENTE);
    }

    @Test
    void uneSuppressionRefuseeParLeStockageResteDansLaListe() {
        String cite = envoyer(RACINE + "site/logo");
        citerParUrl(cite);
        String id = envoyer(RACINE + "site/recalcitrant");
        nettoyage.executer(false);
        horloge.avancer(Duration.ofDays(8));
        stockage.provoquerEchecsApres(2, 1); // les deux listes réussissent, la suppression échoue

        assertThat(etat(nettoyage.executer(true), id)).isEqualTo(Etat.ECHEC);
        assertThat(orphelins.findByIdPublic(id)).isPresent();
    }
}
