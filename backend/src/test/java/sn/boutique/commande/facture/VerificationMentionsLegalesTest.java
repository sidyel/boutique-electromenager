package sn.boutique.commande.facture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mockito;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.env.MockEnvironment;
import sn.boutique.contenu.depot.PageStatiqueDepot;
import sn.boutique.contenu.depot.ParametresSiteDepot;
import sn.boutique.contenu.modele.PageStatique;
import sn.boutique.contenu.modele.ParametresSite;
import sn.boutique.noyau.config.ProprietesBoutique;

/** Les mentions légales vides (lues en base) avertissent en développement et bloquent la production. */
@ExtendWith(OutputCaptureExtension.class)
class VerificationMentionsLegalesTest {

    private static final List<String> PAGES_LEGALES = List.of("cgv", "mentions-legales", "confidentialite", "livraison",
            "retours-garantie");

    /** Devis et factures lisent les mêmes mentions : une seule absente suffit à refuser le démarrage. */
    @Test
    void chaqueMentionManquanteSuffitARefuserLaProduction() {
        String[] complet = {"Boutique SARL", "0012345", "SN-DKR-2026-B-1", "Avenue Cheikh Anta Diop, Dakar"};
        String[] noms = {"raison sociale", "NINEA", "RCCM", "adresse du siège"};
        for (int i = 0; i < noms.length; i++) {
            String[] v = complet.clone();
            v[i] = " ";
            VerificationMentionsLegales garde = verification(parametres(v[0], v[1], v[2], v[3]), true, false, "prod");
            org.assertj.core.api.Assertions.assertThatThrownBy(garde::verifier)
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining(noms[i]);
        }
    }

    private static VerificationMentionsLegales verification(ParametresSite parametres, boolean obligatoires,
                                                            boolean indexation, String... profils) {
        return verification(parametres, pagesPretes(), obligatoires, indexation, profils);
    }

    /** Cinq pages légales publiées, relues, sans bandeau : rien à reprendre. */
    private static PageStatiqueDepot pagesPretes() {
        PageStatiqueDepot pages = Mockito.mock(PageStatiqueDepot.class);
        for (String slug : PAGES_LEGALES) {
            PageStatique prete = page(true, false, "Texte relu et complété.");
            Mockito.when(pages.findBySlug(slug)).thenReturn(Optional.of(prete));
        }
        return pages;
    }

    private static PageStatique page(boolean publiee, boolean aRelire, String contenu) {
        PageStatique p = Mockito.mock(PageStatique.class);
        Mockito.when(p.isPubliee()).thenReturn(publiee);
        Mockito.when(p.isARelire()).thenReturn(aRelire);
        Mockito.when(p.getContenu()).thenReturn(contenu);
        return p;
    }

    private static VerificationMentionsLegales verification(ParametresSite parametres, PageStatiqueDepot pages,
                                                            boolean obligatoires, boolean indexation, String... profils) {
        MockEnvironment environnement = new MockEnvironment();
        environnement.setActiveProfiles(profils);
        ParametresSiteDepot depot = Mockito.mock(ParametresSiteDepot.class);
        Mockito.when(depot.lire()).thenCallRealMethod();
        Mockito.when(depot.findById(ParametresSite.ID_UNIQUE)).thenReturn(Optional.of(parametres));
        return new VerificationMentionsLegales(new ProprietesFacture(obligatoires),
                new ProprietesBoutique("https://boutique.sn", List.of("https://boutique.sn"), indexation),
                environnement, depot, pages);
    }

    private static ParametresSite vide() {
        return parametres(null, " ", "", null);
    }

    private static ParametresSite complete() {
        return parametres("Boutique SARL", "0012345", "SN-DKR-2026-B-1", "Avenue Cheikh Anta Diop, Dakar");
    }

    private static ParametresSite parametres(String raison, String ninea, String rccm, String siege) {
        ParametresSite p = Mockito.mock(ParametresSite.class);
        Mockito.when(p.getFactureRaisonSociale()).thenReturn(raison);
        Mockito.when(p.getFactureNinea()).thenReturn(ninea);
        Mockito.when(p.getFactureRccm()).thenReturn(rccm);
        Mockito.when(p.getFactureAdresseSiege()).thenReturn(siege);
        return p;
    }

    @Test
    void enDeveloppementLesMentionsVidesDonnentUnAvertissementSansBloquer(CapturedOutput sortie) {
        assertThatCode(() -> verification(vide(), true, false, "dev").verifier()).doesNotThrowAnyException();

        assertThat(sortie.getOut()).contains("AVERTISSEMENT", "raison sociale", "NINEA", "RCCM", "adresse du siège",
                "/api/admin/parametres/facturation");
    }

    @Test
    void lIndexationAutoriseeBloqueTantQueLesMentionsSontVides() {
        assertThatThrownBy(() -> verification(vide(), true, true, "dev").verifier())
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("NINEA");
    }

    @Test
    void leProfilProdBloqueMaisPasLaDemonstration() {
        assertThatThrownBy(() -> verification(vide(), true, false, "prod").verifier())
                .isInstanceOf(IllegalStateException.class);
        assertThatCode(() -> verification(vide(), true, false, "prod", "demo").verifier()).doesNotThrowAnyException();
        // Désactivation explicite (pile de développement locale en profil prod)
        assertThatCode(() -> verification(vide(), false, false, "prod").verifier()).doesNotThrowAnyException();
    }

    @Test
    void desMentionsCompletesNeBloquentJamaisEtNeFontAucuneAlerte(CapturedOutput sortie) {
        assertThatCode(() -> verification(complete(), true, true, "prod").verifier()).doesNotThrowAnyException();
        assertThat(sortie.getOut()).doesNotContain("AVERTISSEMENT");
    }

    // ------------------------------------------------------------------------------------------ pages légales

    private static VerificationMentionsLegales avecPage(String slug, PageStatique page, boolean indexation, String... profils) {
        PageStatiqueDepot pages = pagesPretes();
        Mockito.when(pages.findBySlug(slug)).thenReturn(Optional.ofNullable(page));
        ParametresSite complet = complete();
        return verification(complet, pages, true, indexation, profils);
    }

    @Test
    void enProductionUnePageLegaleAvecLeBandeauJuristeBloqueLeDemarrage() {
        PageStatique modele = page(true, false, "<p class=\"bandeau\">À FAIRE RELIRE PAR UN JURISTE</p> Conditions…");
        assertThatThrownBy(() -> avecPage("cgv", modele, true, "dev").verifier())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Pages légales non prêtes").hasMessageContaining("Conditions générales de vente")
                .hasMessageNotContaining("Mentions légales");
        assertThatThrownBy(() -> avecPage("cgv", modele, false, "prod").verifier()).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void uneSeulePageNonPubliee_nonMarqueeRelue_ouAbsenteSuffitABloquer() {
        assertThatThrownBy(() -> avecPage("livraison", page(false, false, "Texte"), true, "dev").verifier())
                .hasMessageContaining("Livraison");
        assertThatThrownBy(() -> avecPage("confidentialite", page(true, true, "Texte"), true, "dev").verifier())
                .hasMessageContaining("Politique de confidentialité");
        assertThatThrownBy(() -> avecPage("retours-garantie", null, true, "dev").verifier())
                .hasMessageContaining("Retours et garantie");
    }

    @Test
    void lesCinqPagesRelueEtPublieesLaissentDemarrerEnProduction() {
        ParametresSite complet = complete();
        PageStatiqueDepot pages = pagesPretes();
        assertThatCode(() -> verification(complet, pages, true, true, "prod").verifier()).doesNotThrowAnyException();
    }

    @Test
    void horsProductionLesPagesNonRelues_avertissentSansBloquer(CapturedOutput sortie) {
        PageStatique modele = page(true, true, "À FAIRE RELIRE PAR UN JURISTE");
        assertThatCode(() -> avecPage("cgv", modele, false, "dev").verifier()).doesNotThrowAnyException();
        assertThat(sortie.getOut()).contains("pages légales non prêtes", "Conditions générales de vente");
        // Démonstration et pile locale en profil prod (mentions obligatoires coupées) : jamais bloquées
        assertThatCode(() -> avecPage("cgv", modele, false, "prod", "demo").verifier()).doesNotThrowAnyException();
        PageStatiqueDepot pages = pagesPretes();
        ParametresSite complet = complete();
        Mockito.when(pages.findBySlug("cgv")).thenReturn(Optional.of(modele));
        assertThatCode(() -> verification(complet, pages, false, false, "prod").verifier()).doesNotThrowAnyException();
    }
}
