package sn.boutique.serveur;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import sn.boutique.commande.facture.ProprietesFacture;
import sn.boutique.media.ReferencesMedias;
import sn.boutique.noyau.config.ProprietesBoutique;

/** Gardes de démarrage propres à la mise en ligne. */
class VerificationEnvironnementTest {

    private final ReferencesMedias references = mock(ReferencesMedias.class);

    /** Réglages d'un démarrage ; les valeurs par défaut sont celles d'une production saine, non indexée. */
    private final class Cas {
        private String url = "https://boutique.sn";
        private boolean indexation;
        private boolean mentions = true;
        private final MockEnvironment environnement = new MockEnvironment();

        Cas(String... profils) {
            environnement.setActiveProfiles(profils);
        }

        Cas url(String valeur) {
            url = valeur;
            return this;
        }

        Cas indexation() {
            indexation = true;
            return this;
        }

        Cas sansMentions() {
            mentions = false;
            return this;
        }

        Cas avec(String propriete) {
            environnement.setProperty(propriete, "true");
            return this;
        }

        VerificationEnvironnement demarrer() {
            return new VerificationEnvironnement(new ProprietesBoutique(url, List.of(url), indexation),
                    new ProprietesFacture(mentions), environnement, references);
        }
    }

    private void refuse(Cas cas, String raison) {
        assertThatThrownBy(cas::demarrer).isInstanceOf(IllegalStateException.class).hasMessageContaining(raison);
    }

    private void accepte(Cas cas) {
        assertThatCode(() -> cas.demarrer().verifierLesImagesDeDemonstration()).doesNotThrowAnyException();
    }

    @Test
    void laDemonstrationNEstJamaisIndexee() {
        refuse(new Cas("prod", "demo").indexation(), "demo");
        accepte(new Cas("prod", "demo").sansMentions());
    }

    @Test
    void laProductionExigeHttps() {
        refuse(new Cas("prod").url("http://boutique.sn"), "https");
        refuse(new Cas("dev").url("http://boutique.sn").indexation(), "https");
        // Pile locale en profil prod : sur la machine seulement
        accepte(new Cas("prod").url("http://localhost").sansMentions());
        accepte(new Cas("dev").url("http://localhost:4210"));
    }

    @Test
    void lesMentionsNeSontFacultativesQuEnPreparation() {
        refuse(new Cas("prod").sansMentions(), "FACTURE_MENTIONS_OBLIGATOIRES");
        accepte(new Cas("prod").sansMentions().avec("boutique.preparation"));
        accepte(new Cas("prod"));
    }

    @Test
    void lePreparationInterditLIndexationEtLesFlux() {
        refuse(new Cas("prod").indexation().avec("boutique.preparation"), "préparation");
        refuse(new Cas("prod").avec("boutique.preparation").avec("boutique.flux.actifs"), "préparation");
    }

    @Test
    void uneBaseDeProductionQuiCiteDesImagesDeDemonstrationEstRefusee() {
        when(references.citant("/demo/images/")).thenReturn(List.of("/demo/images/casque.webp"));

        assertThatThrownBy(() -> new Cas("prod").demarrer().verifierLesImagesDeDemonstration())
                .hasMessageContaining("démonstration");
        assertThatThrownBy(() -> new Cas("prod").avec("boutique.preparation").demarrer().verifierLesImagesDeDemonstration())
                .hasMessageContaining("démonstration");
        accepte(new Cas("prod", "demo"));
        accepte(new Cas("prod").url("http://localhost"));
    }
}
