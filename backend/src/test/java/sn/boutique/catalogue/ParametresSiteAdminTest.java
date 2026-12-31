package sn.boutique.catalogue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import sn.boutique.support.JwtEquipe;
import tools.jackson.databind.JsonNode;

/**
 * Écran des paramètres (6e) : lecture par section, écriture avec verrou optimiste, validations, avertissement sur un
 * moyen de paiement inactif, réauthentification du paiement à la livraison, aperçu de facture, journal, rôles et
 * rafraîchissement du cache public. La ligne partagée {@code parametres_site} est restaurée après chaque test.
 */
class ParametresSiteAdminTest extends CatalogueTestBase {

    private static final String BASE = "/api/admin/parametres/site";

    @Autowired
    JdbcClient jdbc;

    private ResultActions appel(MockHttpServletRequestBuilder requete, String corps, String role) throws Exception {
        return appel(requete, corps, JwtEquipe.pour(jdbc, role));
    }

    private ResultActions appel(MockHttpServletRequestBuilder requete, String corps,
                                org.springframework.test.web.servlet.request.RequestPostProcessor jeton) throws Exception {
        requete.with(jeton);
        if (corps != null) {
            requete.contentType(MediaType.APPLICATION_JSON).content(corps);
        }
        return mockMvc.perform(requete);
    }

    private JsonNode lire() throws Exception {
        return corps(appel(get(BASE), null, "ADMIN").andExpect(status().isOk()));
    }

    private long version() throws Exception {
        return lire().get("version").asLong();
    }

    private ResultActions ecrire(String section, String corps) throws Exception {
        return appel(put(BASE + "/" + section + "?version=" + version()), corps, "ADMIN");
    }

    private long compter(String condition) {
        return jdbc.sql("select count(*) from journal_administration where " + condition).query(Long.class).single();
    }

    // ------------------------------------------------------------------------------------------ lecture

    @Test
    void lectureParSectionsAvecVersionEtPointsDePreparation() throws Exception {
        JsonNode p = lire();
        assertThat(p.has("identite") && p.has("coordonnees") && p.has("boutiquePhysique") && p.has("retours")
                && p.has("livraison") && p.has("paiementLivraison") && p.has("promesses") && p.has("ficheProduit")
                && p.has("suivi") && p.has("modesPaiement") && p.has("preparation")).isTrue();
        assertThat(p.get("ficheProduit").get("seuilParDefaut").asInt()).isPositive();
        // Les points de préparation portent une gravité et la section où corriger
        p.get("preparation").forEach(point -> {
            assertThat(point.get("gravite").asString()).isIn("BLOQUANT", "RECOMMANDE", "INFO");
            assertThat(point.get("section").asString()).isNotBlank();
        });
    }

    @Test
    void lesMentionsLegalesVidesSontSignaleesCommeBloquantes() throws Exception {
        jdbc.sql("update parametres_site set facture_raison_sociale = null, facture_ninea = null where id = 1").update();
        JsonNode points = lire().get("preparation");
        boolean trouve = false;
        for (JsonNode point : points) {
            if ("MENTIONS_LEGALES".equals(point.get("code").asString())) {
                trouve = true;
                assertThat(point.get("gravite").asString()).isEqualTo("BLOQUANT");
                assertThat(point.get("message").asString()).contains("raison sociale", "NINEA");
            }
        }
        assertThat(trouve).isTrue();
    }

    private static final String[] PAGES_LEGALES = {"cgv", "mentions-legales", "confidentialite", "livraison", "retours-garantie"};

    private String messagePagesLegales() throws Exception {
        for (JsonNode point : lire().get("preparation")) {
            if ("PAGES_LEGALES".equals(point.get("code").asString())) {
                assertThat(point.get("gravite").asString()).isEqualTo("BLOQUANT");
                assertThat(point.get("section").asString()).isEqualTo("pages");
                return point.get("message").asString();
            }
        }
        return null;
    }

    @Test
    void lesPagesLegalesNonRelues_ouAbsentes_restentBloquantesJusquAuMarquageCommeRelues() throws Exception {
        jdbc.sql("delete from page_statique where slug in ('cgv', 'mentions-legales', 'confidentialite', 'livraison', 'retours-garantie')").update();
        try {
            // Aucune page : les cinq sont à reprendre
            assertThat(messagePagesLegales()).contains("Conditions générales de vente", "Mentions légales", "Livraison");
            for (String slug : PAGES_LEGALES) {
                appel(post("/api/admin/pages/modeles/" + slug), null, "ADMIN").andExpect(status().isCreated());
            }
            // Créées depuis le modèle : brouillon « à relire » avec le bandeau du juriste
            assertThat(messagePagesLegales()).contains("Retours et garantie");
            // Relues et publiées, sauf une qui garde le bandeau du modèle
            jdbc.sql("update page_statique set publiee = true, a_relire = false, contenu = '<p>Texte relu.</p>' where slug in "
                    + "('cgv', 'mentions-legales', 'confidentialite', 'livraison')").update();
            String reste = messagePagesLegales();
            assertThat(reste).contains("Retours et garantie").doesNotContain("Livraison").doesNotContain("Conditions générales");
            // Une page relue mais encore marquée « à relire » reste signalée
            jdbc.sql("update page_statique set publiee = true, a_relire = false, contenu = '<p>Relu</p>' where slug = 'retours-garantie'").update();
            jdbc.sql("update page_statique set a_relire = true where slug = 'cgv'").update();
            assertThat(messagePagesLegales()).contains("Conditions générales de vente").doesNotContain("Mentions légales");
            // Tout est relu et publié : le point disparaît
            jdbc.sql("update page_statique set a_relire = false where slug = 'cgv'").update();
            assertThat(messagePagesLegales()).isNull();
            // Dépubliée : de nouveau signalée
            jdbc.sql("update page_statique set publiee = false where slug = 'livraison'").update();
            assertThat(messagePagesLegales()).contains("Livraison");
        } finally {
            jdbc.sql("delete from page_statique where slug in ('cgv', 'mentions-legales', 'confidentialite', 'livraison', 'retours-garantie')").update();
        }
    }

    // ------------------------------------------------------------------------------------------ coordonnées

    @Test
    void lesCoordonneesSontEnregistreesAuFormatInternationalEtVidentLeCachePublic() throws Exception {
        mockMvc.perform(get("/api/parametres")).andExpect(status().isOk()); // remplit le cache
        long avant = version();
        ecrire("coordonnees", """
                {"telephone":"77 123 45 67","whatsapp":"+221 78 765 43 21","email":"Contact@Exemple.SN",
                 "adresse":"Avenue Cheikh Anta Diop, Dakar","horaires":"Lun.-sam. 9 h-19 h",
                 "reseauxSociaux":{"facebook":"https://facebook.com/boutique","instagram":""}}
                """).andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(avant + 1))
                .andExpect(jsonPath("$.coordonnees.telephone").value("+221771234567"))
                .andExpect(jsonPath("$.coordonnees.whatsapp").value("+221787654321"))
                .andExpect(jsonPath("$.coordonnees.email").value("contact@exemple.sn"))
                .andExpect(jsonPath("$.coordonnees.reseauxSociaux.facebook").value("https://facebook.com/boutique"))
                .andExpect(jsonPath("$.coordonnees.reseauxSociaux.instagram").doesNotExist());
        // Le cache des paramètres publics est vidé : le visiteur voit tout de suite le nouveau numéro
        mockMvc.perform(get("/api/parametres")).andExpect(jsonPath("$.telephone").value("+221771234567"));
        assertThat(compter("action = 'PARAMETRES_COORDONNEES_MODIFIES'")).isPositive();
    }

    @Test
    void telephoneInvalideEtReseauxNonSecurisesSontRefuses() throws Exception {
        ecrire("coordonnees", """
                {"telephone":"12","reseauxSociaux":{}}
                """).andExpect(status().isUnprocessableContent());
        ecrire("coordonnees", """
                {"reseauxSociaux":{"facebook":"http://facebook.com/x"}}
                """).andExpect(status().isBadRequest());
        ecrire("coordonnees", """
                {"reseauxSociaux":{"myspace":"https://myspace.com/x"}}
                """).andExpect(status().isBadRequest());
        ecrire("coordonnees", """
                {"email":"pas-un-email","reseauxSociaux":{}}
                """).andExpect(status().isBadRequest());
    }

    // ------------------------------------------------------------------------------------------ verrou optimiste

    @Test
    void uneVersionPerimeeEstRefuseeSansRienEcraser() throws Exception {
        long lue = version();
        appel(put(BASE + "/identite?version=" + lue), """
                {"nomSite":"Premier nom"}
                """, "ADMIN").andExpect(status().isOk());
        // Le second administrateur avait lu la même version : il est refusé, le premier nom reste
        appel(put(BASE + "/identite?version=" + lue), """
                {"nomSite":"Second nom"}
                """, "ADMIN").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MODIFICATION_CONCURRENTE"));
        assertThat(lire().get("identite").get("nomSite").asString()).isEqualTo("Premier nom");
    }

    // ------------------------------------------------------------------------------------------ cohérence

    @Test
    void uneBoutiquePubliqueExigeUneAdresseCompleteEtDesHorairesValides() throws Exception {
        ecrire("boutique-physique", """
                {"active":true,"rue":"Rue 1","ville":"","region":"Dakar","horaires":[]}
                """).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("BOUTIQUE_ADRESSE_INCOMPLETE"));
        ecrire("boutique-physique", """
                {"active":false,"horaires":[{"jours":["MONDAY"],"ouverture":"19:00","fermeture":"09:00"}]}
                """).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("HORAIRES_INVALIDES"));
        ecrire("boutique-physique", """
                {"active":false,"latitude":14.69,"horaires":[]}
                """).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("COORDONNEES_INCOMPLETES"));
        ecrire("boutique-physique", """
                {"active":true,"rue":"Avenue Bourguiba","ville":"Dakar","region":"Dakar","latitude":14.69,"longitude":-17.45,
                 "horaires":[{"jours":["MONDAY","TUESDAY"],"ouverture":"09:00","fermeture":"19:00"}]}
                """).andExpect(status().isOk())
                .andExpect(jsonPath("$.boutiquePhysique.active").value(true))
                .andExpect(jsonPath("$.boutiquePhysique.horaires.length()").value(1));
    }

    @Test
    void laPolitiqueDeRetourEstCoherente() throws Exception {
        ecrire("retours", """
                {"acceptes":true,"delaiJours":null,"frais":"GRATUIT","enBoutique":true,"parLivreur":false}
                """).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("DELAI_RETOUR_REQUIS"));
        ecrire("retours", """
                {"acceptes":true,"delaiJours":7,"frais":"GRATUIT","enBoutique":false,"parLivreur":false}
                """).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MODE_RETOUR_REQUIS"));
        ecrire("retours", """
                {"acceptes":false,"delaiJours":null,"frais":"GRATUIT","enBoutique":false,"parLivreur":false}
                """).andExpect(status().isOk()).andExpect(jsonPath("$.retours.acceptes").value(false));
    }

    // ------------------------------------------------------------------------------------------ avertissement paiement

    @Test
    void unTexteQuiCiteUnPaiementInactifDemandeConfirmationPuisSEnregistre() throws Exception {
        jdbc.sql("update parametres_site set paiement_livraison_actif = false where id = 1").update();
        String corps = """
                {"messageBarreSuperieure":"Paiement à la livraison à Dakar","elementsConfiance":[]}
                """;
        appel(put(BASE + "/promesses?version=" + version()), corps, "ADMIN").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("AVERTISSEMENT"))
                .andExpect(jsonPath("$.avertissements[0]").value(org.hamcrest.Matchers.containsString("livraison")));
        assertThat(lire().get("promesses").get("messageBarreSuperieure").isNull()
                || !lire().get("promesses").get("messageBarreSuperieure").asString().contains("Paiement")).isTrue();

        // « Enregistrer quand même »
        appel(put(BASE + "/promesses?confirmer=true&version=" + version()), corps, "ADMIN").andExpect(status().isOk())
                .andExpect(jsonPath("$.promesses.messageBarreSuperieure").value("Paiement à la livraison à Dakar"));
    }

    @Test
    void unTexteSansPaiementInactifOuUnPaiementActifNeDeclenchePasDAvertissement() throws Exception {
        jdbc.sql("update parametres_site set paiement_livraison_actif = true where id = 1").update();
        ecrire("promesses", """
                {"messageBarreSuperieure":"Paiement à la livraison à Dakar","elementsConfiance":
                 [{"icone":"LIVRAISON","titre":"Livraison à Dakar en 24 h","texte":"Commande avant 16 h"}]}
                """).andExpect(status().isOk())
                .andExpect(jsonPath("$.promesses.elementsConfiance.length()").value(1));
    }

    @Test
    void unElementDeConfianceSansTitreEstIgnoreEtSixAuPlus() throws Exception {
        ecrire("promesses", """
                {"messageBarreSuperieure":null,"elementsConfiance":[{"icone":"SAV","titre":" ","texte":"orphelin"},
                 {"icone":"GARANTIE","titre":"Garantie 12 mois","texte":null}]}
                """).andExpect(status().isOk())
                .andExpect(jsonPath("$.promesses.elementsConfiance.length()").value(1));
        ecrire("promesses", "{\"messageBarreSuperieure\":null,\"elementsConfiance\":["
                + "{\"titre\":\"a\"},{\"titre\":\"b\"},{\"titre\":\"c\"},{\"titre\":\"d\"},{\"titre\":\"e\"},{\"titre\":\"f\"},{\"titre\":\"g\"}]}")
                .andExpect(status().isBadRequest());
    }

    // ------------------------------------------------------------------------------------------ paiement à la livraison

    @Test
    void lesReglagesDuPaiementALaLivraisonExigentLaReauthentification() throws Exception {
        String corps = """
                {"actif":true,"montantMax":300000,"maxNonConfirmees":3,"delaiAnnulationHeures":12,"delaiPaiementMobileMinutes":45}
                """;
        long v = version();
        appel(put(BASE + "/paiement-livraison?version=" + v), corps, "ADMIN").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("REAUTHENTIFICATION_REQUISE"));
        assertThat(jdbc.sql("select paiement_livraison_montant_max from parametres_site where id = 1")
                .query(Long.class).single()).isNotEqualTo(300_000L);

        appel(put(BASE + "/paiement-livraison?version=" + v), corps, JwtEquipe.avecReauthentification(jdbc, "ADMIN"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paiementLivraison.montantMax").value(300_000))
                .andExpect(jsonPath("$.paiementLivraison.delaiPaiementMobileMinutes").value(45));
    }

    @Test
    void laVenteSurCommandeEstCoupeeParDefautEtSActiveAvecLeCode() throws Exception {
        assertThat(lire().get("surCommande").get("active").asBoolean()).isFalse();
        String corps = """
                {"active":true,"acomptePourcent":40,"quantiteMax":3,"delaiVerificationHeures":12,
                 "delaiAcompteHeures":72,"delaiAnnulationHeures":24,"acompteEncaissable":false}
                """;
        long v = version();
        appel(put(BASE + "/sur-commande?version=" + v), corps, "ADMIN").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("REAUTHENTIFICATION_REQUISE"));
        assertThat(jdbc.sql("select vente_sur_commande_active from parametres_site where id = 1")
                .query(Boolean.class).single()).isFalse();

        appel(put(BASE + "/sur-commande?version=" + v), corps, JwtEquipe.avecReauthentification(jdbc, "ADMIN"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.surCommande.active").value(true))
                .andExpect(jsonPath("$.surCommande.acomptePourcent").value(40))
                .andExpect(jsonPath("$.surCommande.delaiAcompteHeures").value(72));
        assertThat(jdbc.sql("select sur_commande_quantite_max from parametres_site where id = 1")
                .query(Integer.class).single()).isEqualTo(3);

        appel(put(BASE + "/sur-commande?version=" + version()), """
                {"active":true,"acomptePourcent":0,"quantiteMax":100,"delaiVerificationHeures":0,
                 "delaiAcompteHeures":241,"delaiAnnulationHeures":169,"acompteEncaissable":true}
                """, JwtEquipe.avecReauthentification(jdbc, "ADMIN")).andExpect(status().isBadRequest());
    }

    @Test
    void lesBornesDuPaiementALaLivraisonSontValidees() throws Exception {
        appel(put(BASE + "/paiement-livraison?version=" + version()), """
                {"actif":true,"montantMax":-1,"maxNonConfirmees":0,"delaiAnnulationHeures":999,"delaiPaiementMobileMinutes":1}
                """, JwtEquipe.avecReauthentification(jdbc, "ADMIN")).andExpect(status().isBadRequest());
    }

    // ------------------------------------------------------------------------------------------ fiche produit et suivi

    @Test
    void ficheProduitEtSeuilDesMeilleuresVentes() throws Exception {
        ecrire("fiche-produit", """
                {"boutonPrincipal":"WHATSAPP","quantiteMaxParLigne":3,"avisReservesAuxAcheteurs":false,"seuilMeilleuresVentes":20}
                """).andExpect(status().isOk())
                .andExpect(jsonPath("$.ficheProduit.boutonPrincipal").value("WHATSAPP"))
                .andExpect(jsonPath("$.ficheProduit.seuilMeilleuresVentes").value(20));
        assertThat(jdbc.sql("select quantite_max_par_ligne from parametres_site where id = 1").query(Integer.class).single())
                .isEqualTo(3);
        // Seuil vide : retour à la valeur par défaut de la configuration
        ecrire("fiche-produit", """
                {"boutonPrincipal":"PANIER","quantiteMaxParLigne":5,"avisReservesAuxAcheteurs":true,"seuilMeilleuresVentes":null}
                """).andExpect(status().isOk()).andExpect(jsonPath("$.ficheProduit.seuilMeilleuresVentes").doesNotExist());
        ecrire("fiche-produit", """
                {"boutonPrincipal":"PANIER","quantiteMaxParLigne":100,"avisReservesAuxAcheteurs":true,"seuilMeilleuresVentes":0}
                """).andExpect(status().isBadRequest());
    }

    @Test
    void leSeuilReglePiloteLAccueilEtLeCacheEstVide() throws Exception {
        // Seuil inatteignable : jamais de « Meilleures ventes », l'accueil affiche la sélection du moment
        ecrire("fiche-produit", """
                {"boutonPrincipal":"PANIER","quantiteMaxParLigne":5,"avisReservesAuxAcheteurs":true,"seuilMeilleuresVentes":1000}
                """).andExpect(status().isOk());
        JsonNode sections = corps(mockMvc.perform(get("/api/accueil")).andExpect(status().isOk())).get("sections");
        for (JsonNode section : sections) {
            assertThat(section.get("code").asString()).isNotEqualTo("meilleures-ventes");
        }
    }

    @Test
    void lesIdentifiantsDeSuiviSontValidesEnFormatEtStockes() throws Exception {
        ecrire("suivi", """
                {"idGoogleTagManager":"GTM-ABC1234","idGa4":"G-ABCDE12345","idGoogleAds":"AW-123456789",
                 "libelleConversionAchat":"abc/xyz","idPixelMeta":"1234567890123456","codeVerificationGoogle":"google-site_abc=",
                 "codeVerificationMeta":""}
                """).andExpect(status().isOk())
                .andExpect(jsonPath("$.suivi.idGoogleTagManager").value("GTM-ABC1234"))
                .andExpect(jsonPath("$.suivi.idPixelMeta").value("1234567890123456"))
                .andExpect(jsonPath("$.suivi.codeVerificationMeta").doesNotExist());
        for (String invalide : new String[] {"{\"idGoogleTagManager\":\"gtm-abc\"}", "{\"idGa4\":\"UA-123\"}",
                "{\"idGoogleAds\":\"AW-abc\"}", "{\"idPixelMeta\":\"12\"}", "{\"codeVerificationGoogle\":\"<script>\"}"}) {
            ecrire("suivi", invalide).andExpect(status().isBadRequest());
        }
        // Vider un identifiant le retire
        ecrire("suivi", "{}").andExpect(status().isOk()).andExpect(jsonPath("$.suivi.idGa4").doesNotExist());
    }

    // ------------------------------------------------------------------------------------------ aperçu de facture

    @Test
    void apercuDeFactureMarqueApercuSansNumeroNiEcriture() throws Exception {
        String avant = jdbc.sql("select coalesce(facture_raison_sociale, '') from parametres_site where id = 1")
                .query(String.class).single();
        appel(post("/api/admin/parametres/facturation/apercu"), """
                {"raisonSociale":"Boutique Test SARL","ninea":"123456789","rccm":null,"adresseSiege":" ",
                 "regimeTva":"ASSUJETTI","tauxTvaBp":1800,"mentionTva":"TVA 18 % incluse"}
                """, "ADMIN").andExpect(status().isOk())
                .andExpect(jsonPath("$.marque").value("APERÇU"))
                .andExpect(jsonPath("$.numero").value(org.hamcrest.Matchers.containsString("Aucun numéro")))
                .andExpect(jsonPath("$.totalTtc").value(118_000))
                .andExpect(jsonPath("$.totalHt").value(100_000))
                .andExpect(jsonPath("$.totalTva").value(18_000))
                .andExpect(jsonPath("$.manquantes[0]").value("RCCM"));
        appel(post("/api/admin/parametres/facturation/apercu"), """
                {"raisonSociale":"X","regimeTva":"NON_APPLICABLE","tauxTvaBp":1800,"mentionTva":"TVA non applicable"}
                """, "ADMIN").andExpect(jsonPath("$.totalTva").value(0)).andExpect(jsonPath("$.totalHt").value(118_000));
        assertThat(jdbc.sql("select coalesce(facture_raison_sociale, '') from parametres_site where id = 1")
                .query(String.class).single()).isEqualTo(avant);
    }

    // ------------------------------------------------------------------------------------------ rôles

    @Test
    void seulsAdminEtSuperAdminLisentEtModifient() throws Exception {
        long v = version();
        for (String role : new String[] {"SERVICE_CLIENT", "GESTIONNAIRE_STOCK", "CLIENT"}) {
            appel(get(BASE), null, role).andExpect(status().isForbidden());
            appel(put(BASE + "/identite?version=" + v), "{\"nomSite\":\"Intrus\"}", role).andExpect(status().isForbidden());
        }
        mockMvc.perform(get(BASE)).andExpect(status().isUnauthorized());
        appel(put(BASE + "/identite?version=" + v), "{\"nomSite\":\"Nom SA\"}", "SUPER_ADMIN").andExpect(status().isOk());
    }
}
