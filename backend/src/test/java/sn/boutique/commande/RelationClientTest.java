package sn.boutique.commande;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.ResultActions;
import sn.boutique.catalogue.modele.VarianteProduit;
import sn.boutique.compte.modele.Role;
import sn.boutique.compte.modele.Utilisateur;
import sn.boutique.support.FabriqueCatalogue;
import sn.boutique.media.ImagesDeTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import sn.boutique.support.ClientMailpit;
import sn.boutique.support.FauxNotificationClient;
import sn.boutique.support.FauxStockageMedia;
import tools.jackson.databind.JsonNode;

/**
 * Relation client du back-office (6f-3) : clients en lecture seule et export protégé, blocage du paiement à la livraison par
 * téléphone (motif obligatoire, réversible, mobile money conservé, message neutre), modération des avis (ADR 0004), SAV (création
 * au nom d'un client, messages, statuts, photos) et journal des conversions en lecture seule.
 */
class RelationClientTest extends CommandeTestBase {

    @Value("${test.mailpit.url}")
    private String urlMailpit;

    @Autowired
    FauxStockageMedia stockage;

    private static final AtomicLong COMPTEUR = new AtomicLong(System.nanoTime() % 1_000_000);

    private static String telephone() {
        return "77%07d".formatted(COMPTEUR.incrementAndGet() % 10_000_000);
    }

    private String equipe(Role role) {
        return acces(utilisateur(role));
    }

    private ResultActions appel(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder requete, String acces,
                                String corps) throws Exception {
        return envoyer(requete, null, acces, corps);
    }

    private long journal(String action) {
        return compter("select count(*) from journal_administration where action = ?", action);
    }

    // ------------------------------------------------------------------------------------------ blocage COD

    @Test
    void unNumeroBloqueNePeutPlusPayerALaLivraisonMaisGardeLeMobileMoney() throws Exception {
        String admin = equipe(Role.SERVICE_CLIENT);
        String tel = telephone();
        VarianteProduit variante = variante(100_000, 10);

        appel(post("/api/admin/blocages-telephone"), admin, "{\"telephone\":\"%s\",\"motif\":\"\"}".formatted(tel))
                .andExpect(status().isBadRequest());
        JsonNode blocage = corps(appel(post("/api/admin/blocages-telephone"), admin,
                "{\"telephone\":\"%s\",\"motif\":\"Colis refusé deux fois à Pikine\"}".formatted(tel)).andExpect(status().isCreated()));
        assertThat(blocage.get("telephone").asString()).isEqualTo("+221" + tel);
        assertThat(blocage.get("bloquePar").asString()).isNotBlank();
        appel(post("/api/admin/blocages-telephone"), admin, "{\"telephone\":\"+221%s\",\"motif\":\"Doublon volontaire\"}".formatted(tel))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("TELEPHONE_DEJA_BLOQUE"));

        String jeton = panierAvec(variante, 1);
        commander(jeton, null, cle(), requete(tel, "A_LA_LIVRAISON", 102_000))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("PAIEMENT_LIVRAISON_INDISPONIBLE"))
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("refusé"))))
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("mobile money")));
        // Le mobile money reste possible avec le même numéro
        commander(jeton, null, cle(), requete(tel, "MOBILE_MONEY", 102_000)).andExpect(status().isCreated());
        assertThat(journal("PAIEMENT_LIVRAISON_BLOQUE")).isPositive();
    }

    @Test
    void lerBlocageSeLeveAvecUnMotifEtLHistoriqueEstConserve() throws Exception {
        String admin = equipe(Role.ADMIN);
        String tel = telephone();
        VarianteProduit variante = variante(100_000, 10);
        JsonNode blocage = corps(appel(post("/api/admin/blocages-telephone"), admin,
                "{\"telephone\":\"%s\",\"motif\":\"Faux numéro suspecté\"}".formatted(tel)).andExpect(status().isCreated()));
        long id = blocage.get("id").asLong();

        appel(post("/api/admin/blocages-telephone/" + id + "/lever"), admin, "{\"motif\":\"\"}").andExpect(status().isBadRequest());
        JsonNode leve = corps(appel(post("/api/admin/blocages-telephone/" + id + "/lever"), admin,
                "{\"motif\":\"Client rappelé, numéro confirmé\"}").andExpect(status().isOk()));
        assertThat(leve.get("leve").asBoolean()).isTrue();
        assertThat(leve.get("motifLevee").asString()).contains("rappelé");
        appel(post("/api/admin/blocages-telephone/" + id + "/lever"), admin, "{\"motif\":\"Deuxième levée inutile\"}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("BLOCAGE_DEJA_LEVE"));

        commander(panierAvec(variante, 1), null, cle(), requete(tel, "A_LA_LIVRAISON", 102_000)).andExpect(status().isCreated());
        // Bloqué de nouveau possible, l'ancien reste dans la liste complète
        appel(post("/api/admin/blocages-telephone"), admin, "{\"telephone\":\"%s\",\"motif\":\"Nouvelle commande refusée\"}".formatted(tel))
                .andExpect(status().isCreated());
        JsonNode tous = corps(appel(get("/api/admin/blocages-telephone?actifs=false"), admin, null).andExpect(status().isOk()));
        assertThat(tous.findValuesAsString("telephone").stream().filter(("+221" + tel)::equals)).hasSize(2);
        assertThat(journal("PAIEMENT_LIVRAISON_DEBLOQUE")).isPositive();
    }

    // ------------------------------------------------------------------------------------------ clients

    private Utilisateur client(String telephone) {
        Utilisateur c = utilisateur(Role.CLIENT);
        jdbc.sql("update utilisateur set telephone = :t, prenom = 'Awa', nom = 'Ndiaye' where id = :id")
                .param("t", "+221" + telephone).param("id", c.getId()).update();
        return c;
    }

    @Test
    void laListeDesClientsSeCherchePuisLaFicheMontreTout() throws Exception {
        String admin = equipe(Role.SERVICE_CLIENT);
        String tel = telephone();
        Utilisateur c = client(tel);
        VarianteProduit variante = variante(100_000, 10);
        commander(panierAvec(variante, 1), acces(c), cle(), requete(tel, "A_LA_LIVRAISON", 102_000)).andExpect(status().isCreated());
        jdbc.sql("update commande set utilisateur_id = :u where telephone_client = :t").param("u", c.getId()).param("t", "+221" + tel).update();
        appel(post("/api/admin/blocages-telephone"), admin, "{\"telephone\":\"%s\",\"motif\":\"Test du drapeau\"}".formatted(tel))
                .andExpect(status().isCreated());

        JsonNode liste = corps(appel(get("/api/admin/clients?q=" + c.getEmail()), admin, null).andExpect(status().isOk()));
        assertThat(liste.get("totalElements").asLong()).isEqualTo(1);
        JsonNode ligne = liste.get("elements").get(0);
        assertThat(ligne.get("nombreCommandes").asLong()).isEqualTo(1);
        assertThat(ligne.get("paiementLivraisonBloque").asBoolean()).isTrue();
        // Par numéro, avec espaces et sans indicatif
        JsonNode parTel = corps(appel(get("/api/admin/clients").param("q", tel.substring(0, 2) + " " + tel.substring(2, 6)), admin, null)
                .andExpect(status().isOk()));
        assertThat(parTel.get("elements").findValues("id").stream().map(JsonNode::asLong)).contains(c.getId());

        JsonNode fiche = corps(appel(get("/api/admin/clients/" + c.getId()), admin, null).andExpect(status().isOk()));
        assertThat(fiche.get("commandes")).hasSize(1);
        assertThat(fiche.get("commandes").get(0).get("modePaiement").asString()).isEqualTo("A_LA_LIVRAISON");
        assertThat(fiche.get("blocageActif").get("motif").asString()).isEqualTo("Test du drapeau");
        assertThat(fiche.get("historiqueBlocages")).hasSize(1);
        assertThat(fiche.has("motDePasseHash")).isFalse();
        appel(get("/api/admin/clients/999999999"), admin, null).andExpect(status().isNotFound());
    }

    @Test
    void lesDonneesPersonnellesNeSeModifientPasDepuisLAdministration() throws Exception {
        String admin = equipe(Role.SUPER_ADMIN);
        Utilisateur c = client(telephone());
        appel(put("/api/admin/clients/" + c.getId()), admin, "{\"nom\":\"Autre\"}").andExpect(status().isMethodNotAllowed());
        appel(delete("/api/admin/clients/" + c.getId()), admin, null).andExpect(status().isMethodNotAllowed());
    }

    @Test
    void lExportDesClientsExigeLaReauthentificationEstReserveAAdministrationEtEstJournalise() throws Exception {
        Utilisateur c = client(telephone());
        jdbc.sql("update utilisateur set prenom = '=HYPERLINK(\"x\")' where id = :id").param("id", c.getId()).update();
        Utilisateur admin = utilisateur(Role.ADMIN);

        appel(get("/api/admin/clients/export.csv"), accesSansReauthentification(admin), null)
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("REAUTHENTIFICATION_REQUISE"));
        appel(get("/api/admin/clients/export.csv"), equipe(Role.SERVICE_CLIENT), null).andExpect(status().isForbidden());

        long avant = journal("EXPORT_CLIENTS");
        String csv = appel(get("/api/admin/clients/export.csv"), acces(admin), null).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(csv).startsWith("﻿Identifiant;Prénom;Nom;E-mail;Téléphone");
        assertThat(csv).contains(c.getEmail());
        assertThat(csv).contains("\"'=HYPERLINK(\"\"x\"\")\"");
        assertThat(journal("EXPORT_CLIENTS")).isEqualTo(avant + 1);
    }

    @Test
    void laGestionDuStockNAccedePasAuxClientsAuxAvisNiAuSav() throws Exception {
        String stock = equipe(Role.GESTIONNAIRE_STOCK);
        for (String route : new String[] {"/api/admin/clients", "/api/admin/avis", "/api/admin/sav", "/api/admin/blocages-telephone"}) {
            appel(get(route), stock, null).andExpect(status().isForbidden());
        }
        appel(get("/api/admin/conversions"), equipe(Role.SERVICE_CLIENT), null).andExpect(status().isForbidden());
    }

    // ------------------------------------------------------------------------------------------ avis

    private long produitId() {
        return enTransaction(e -> {
            var produit = FabriqueCatalogue.produit(e);
            produit.setActif(true);
            e.persist(produit);
            e.flush();
            return produit.getId();
        });
    }

    private long avis(Long utilisateurId, long produitId, int note, boolean verifie) {
        return jdbc.sql("insert into avis (produit_id, utilisateur_id, nom_auteur, note, titre, commentaire, achat_verifie, statut) "
                        + "values (:p, :u, 'Awa D.', :n, 'Très bien', 'Livraison rapide', :v, 'EN_ATTENTE') returning id")
                .param("p", produitId).param("u", utilisateurId).param("n", note).param("v", verifie).query(Long.class).single();
    }

    private double noteProduit(long produitId) {
        return jdbc.sql("select note_moyenne from produit where id = :id").param("id", produitId).query(Double.class).single();
    }

    @Test
    void approuverUnAvisLeFaitCompterDansLaNoteEtLeRejeterDemandeUnMotif() throws Exception {
        String admin = equipe(Role.SERVICE_CLIENT);
        long produit = produitId();
        long bon = avis(client(telephone()).getId(), produit, 5, true);
        long mauvais = avis(client(telephone()).getId(), produit, 1, false);

        JsonNode liste = corps(appel(get("/api/admin/avis"), admin, null).andExpect(status().isOk()));
        assertThat(liste.get("elements").findValues("id").stream().map(JsonNode::asLong)).contains(bon, mauvais);
        JsonNode lu = corps(appel(get("/api/admin/avis/" + bon), admin, null).andExpect(status().isOk()));
        assertThat(lu.get("signature").asString()).isEqualTo("Awa D.");
        assertThat(lu.get("achatVerifie").asBoolean()).isTrue();

        appel(post("/api/admin/avis/" + bon + "/approuver"), admin, "{\"version\":%d}".formatted(lu.get("version").asLong()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.statut").value("APPROUVE"));
        assertThat(noteProduit(produit)).isEqualTo(5.0);

        JsonNode b = corps(appel(get("/api/admin/avis/" + mauvais), admin, null));
        appel(post("/api/admin/avis/" + mauvais + "/rejeter"), admin, "{\"version\":%d,\"motif\":\"\"}".formatted(b.get("version").asLong()))
                .andExpect(status().isBadRequest());
        appel(post("/api/admin/avis/" + mauvais + "/rejeter"), admin,
                "{\"version\":%d,\"motif\":\"Propos injurieux envers le livreur\"}".formatted(b.get("version").asLong()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.statut").value("REJETE"))
                .andExpect(jsonPath("$.motifRejet").value("Propos injurieux envers le livreur"));
        assertThat(noteProduit(produit)).isEqualTo(5.0);
        assertThat(journal("AVIS_APPROUVE")).isPositive();
        assertThat(journal("AVIS_REJETE")).isPositive();

        // Le public ne voit jamais l'avis rejeté ni son motif
        String slug = jdbc.sql("select slug from produit where id = :id").param("id", produit).query(String.class).single();
        JsonNode publics = corps(mockMvc.perform(get("/api/produits/" + slug + "/avis")).andExpect(status().isOk()));
        assertThat(publics.get("elements")).hasSize(1);
        assertThat(publics.toString()).doesNotContain("injurieux");
    }

    @Test
    void deuxModerateursNeSEcrasentPasEtLaReponseDeLaBoutiqueSeRetire() throws Exception {
        String admin = equipe(Role.ADMIN);
        long id = avis(client(telephone()).getId(), produitId(), 4, true);
        long version = corps(appel(get("/api/admin/avis/" + id), admin, null)).get("version").asLong();

        appel(post("/api/admin/avis/" + id + "/approuver"), admin, "{\"version\":%d}".formatted(version)).andExpect(status().isOk());
        appel(post("/api/admin/avis/" + id + "/rejeter"), admin, "{\"version\":%d,\"motif\":\"Décision tardive\"}".formatted(version))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("MODIFICATION_CONCURRENTE"));

        long v2 = corps(appel(get("/api/admin/avis/" + id), admin, null)).get("version").asLong();
        JsonNode repondu = corps(appel(put("/api/admin/avis/" + id + "/reponse"), admin,
                "{\"version\":%d,\"reponse\":\"Merci pour votre retour !\"}".formatted(v2)).andExpect(status().isOk()));
        assertThat(repondu.get("reponseBoutique").asString()).isEqualTo("Merci pour votre retour !");
        assertThat(repondu.get("dateReponse").isNull()).isFalse();
        JsonNode retiree = corps(appel(put("/api/admin/avis/" + id + "/reponse"), admin,
                "{\"version\":%d,\"reponse\":\"  \"}".formatted(repondu.get("version").asLong())).andExpect(status().isOk()));
        assertThat(retiree.get("reponseBoutique").isNull()).isTrue();
    }

    @Test
    void laSignatureAffichéeEstCelleDuPublicMemeSansCompte() throws Exception {
        String admin = equipe(Role.ADMIN);
        long id = avis(null, produitId(), 5, true);
        assertThat(corps(appel(get("/api/admin/avis/" + id), admin, null)).get("signature").asString()).isEqualTo("Client vérifié");
        long anonyme = avis(null, produitId(), 5, false);
        assertThat(corps(appel(get("/api/admin/avis/" + anonyme), admin, null)).get("signature").asString()).isEqualTo("Client");
    }

    // ------------------------------------------------------------------------------------------ SAV

    /** Commande à domicile passée puis marquée livrée (ou autre statut) : numéro, identifiant et première ligne. */
    private long[] commandeAvecStatut(String statut) throws Exception {
        VarianteProduit variante = variante(100_000, 10);
        String tel = telephone();
        JsonNode reponse = corps(commander(panierAvec(variante, 1), null, cle(), requete(tel, "A_LA_LIVRAISON", 102_000))
                .andExpect(status().isCreated()));
        long commande = jdbc.sql("select id from commande where numero = :n").param("n", reponse.get("numero").asString()).query(Long.class).single();
        jdbc.sql("update commande set statut = :s where id = :id").param("s", statut).param("id", commande).update();
        long ligne = jdbc.sql("select id from ligne_commande where commande_id = :id").param("id", commande).query(Long.class).single();
        return new long[] {commande, ligne};
    }

    @Test
    void uneDemandeSavSeCreeAuNomDUnClientSurUneCommandeLivreeEtSuitSonCours() throws Exception {
        String admin = equipe(Role.SERVICE_CLIENT);
        long[] c = commandeAvecStatut("LIVREE");

        JsonNode creee = corps(appel(post("/api/admin/sav"), admin,
                "{\"commandeId\":%d,\"ligneCommandeId\":%d,\"motif\":\"DEFECTUEUX\",\"description\":\"Appareil qui clignote, client appelé\"}"
                        .formatted(c[0], c[1])).andExpect(status().isCreated()));
        long id = creee.get("id").asLong();
        assertThat(creee.get("creeeParEquipe").asBoolean()).isTrue();
        assertThat(creee.get("statut").asString()).isEqualTo("OUVERTE");
        assertThat(creee.get("ligne").get("nomProduit").asString()).isNotBlank();
        assertThat(creee.get("messages")).hasSize(1);
        assertThat(creee.get("messages").get(0).get("noteInterne").asBoolean()).isTrue();

        long v = creee.get("version").asLong();
        JsonNode apresNote = corps(appel(post("/api/admin/sav/" + id + "/messages"), admin,
                "{\"version\":%d,\"contenu\":\"À rappeler demain\",\"noteInterne\":true}".formatted(v)).andExpect(status().isOk()));
        assertThat(apresNote.get("statut").asString()).isEqualTo("OUVERTE");
        JsonNode apresReponse = corps(appel(post("/api/admin/sav/" + id + "/messages"), admin,
                "{\"version\":%d,\"contenu\":\"Nous prenons en charge le remplacement.\",\"noteInterne\":false}"
                        .formatted(apresNote.get("version").asLong())).andExpect(status().isOk()));
        assertThat(apresReponse.get("statut").asString()).isEqualTo("EN_COURS");
        assertThat(apresReponse.get("messages")).hasSize(3);

        // Version périmée : refus
        appel(post("/api/admin/sav/" + id + "/messages"), admin,
                "{\"version\":%d,\"contenu\":\"Message tardif\",\"noteInterne\":false}".formatted(v))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("MODIFICATION_CONCURRENTE"));

        long v3 = apresReponse.get("version").asLong();
        JsonNode resolue = corps(appel(put("/api/admin/sav/" + id + "/statut"), admin,
                "{\"version\":%d,\"statut\":\"RESOLUE\"}".formatted(v3)).andExpect(status().isOk()));
        assertThat(resolue.get("statut").asString()).isEqualTo("RESOLUE");
        appel(put("/api/admin/sav/" + id + "/statut"), admin,
                "{\"version\":%d,\"statut\":\"RESOLUE\"}".formatted(resolue.get("version").asLong())).andExpect(status().isConflict());

        JsonNode actives = corps(appel(get("/api/admin/sav"), admin, null).andExpect(status().isOk()));
        assertThat(actives.get("elements").findValues("id").stream().map(JsonNode::asLong)).doesNotContain(id);
        JsonNode toutes = corps(appel(get("/api/admin/sav?statut=TOUS&q=" + creee.get("commandeNumero").asString()), admin, null));
        assertThat(toutes.get("elements").findValues("id").stream().map(JsonNode::asLong)).contains(id);
        assertThat(journal("SAV_CREE_PAR_EQUIPE")).isPositive();
        assertThat(journal("SAV_STATUT")).isPositive();
    }

    @Test
    void uneDemandeSavExigeUneCommandeExpedieeEtUneLigneDeCetteCommande() throws Exception {
        String admin = equipe(Role.SERVICE_CLIENT);
        long[] attente = commandeAvecStatut("EN_ATTENTE_CONFIRMATION");
        appel(post("/api/admin/sav"), admin, "{\"commandeId\":%d,\"motif\":\"GARANTIE\",\"description\":\"x\"}".formatted(attente[0]))
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("COMMANDE_NON_EXPEDIEE"));
        long[] livree = commandeAvecStatut("EXPEDIEE");
        appel(post("/api/admin/sav"), admin,
                "{\"commandeId\":%d,\"ligneCommandeId\":%d,\"motif\":\"GARANTIE\",\"description\":\"x\"}".formatted(livree[0], attente[1]))
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("LIGNE_HORS_COMMANDE"));
        appel(post("/api/admin/sav"), admin, "{\"commandeId\":999999999,\"motif\":\"GARANTIE\",\"description\":\"x\"}")
                .andExpect(status().isNotFound());
        appel(post("/api/admin/sav"), admin, "{\"commandeId\":%d,\"motif\":\"GARANTIE\",\"description\":\" \"}".formatted(livree[0]))
                .andExpect(status().isBadRequest());
    }

    @Test
    void lesPhotosDUneDemandeSAvAjoutentEtSontLimiteesADix() throws Exception {
        String admin = equipe(Role.SERVICE_CLIENT);
        long[] c = commandeAvecStatut("LIVREE");
        JsonNode d = corps(appel(post("/api/admin/sav"), admin,
                "{\"commandeId\":%d,\"motif\":\"NON_CONFORME\",\"description\":\"Mauvaise couleur\"}".formatted(c[0])).andExpect(status().isCreated()));
        long id = d.get("id").asLong();
        byte[] image = ImagesDeTest.image("png", 1200, 700);
        for (int i = 1; i <= 10; i++) {
            envoyerPhoto(id, admin, image).andExpect(status().isCreated()).andExpect(jsonPath("$.total").value(i));
        }
        envoyerPhoto(id, admin, image).andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("PHOTOS_MAX"));
        assertThat(corps(appel(get("/api/admin/sav/" + id), admin, null)).get("photos")).hasSize(10);
    }

    private ResultActions envoyerPhoto(long id, String acces, byte[] image) throws Exception {
        return mockMvc.perform(multipart("/api/admin/sav/" + id + "/photos").file(new MockMultipartFile("fichier", "photo.png", "image/png", image))
                .header("Authorization", acces).header("Origin", proprietes.urlSiteSansBarre()));
    }

    @Test
    void uneReponseVisibleEstEnvoyeeParEmailAuClientMaisJamaisUneNoteInterne() throws Exception {
        ClientMailpit mailpit = new ClientMailpit(urlMailpit);
        String admin = equipe(Role.SERVICE_CLIENT);
        long[] c = commandeAvecStatut("LIVREE");
        String email = "sav-" + COMPTEUR.incrementAndGet() + "@exemple.sn";
        jdbc.sql("update commande set email_client = :e where id = :id").param("e", email).param("id", c[0]).update();
        JsonNode d = corps(appel(post("/api/admin/sav"), admin,
                "{\"commandeId\":%d,\"motif\":\"GARANTIE\",\"description\":\"Question\"}".formatted(c[0])).andExpect(status().isCreated()));
        long id = d.get("id").asLong();

        // La confirmation de la commande part en asynchrone : elle peut lire la nouvelle adresse et arriver ici
        int dejaRecus = mailpit.compterApresDelai(email);

        JsonNode note = corps(appel(post("/api/admin/sav/" + id + "/messages"), admin,
                "{\"version\":%d,\"contenu\":\"NOTE-SECRETE client difficile\",\"noteInterne\":true}".formatted(d.get("version").asLong()))
                .andExpect(status().isOk()));
        assertThat(mailpit.compterApresDelai(email)).isEqualTo(dejaRecus);

        appel(post("/api/admin/sav/" + id + "/messages"), admin,
                "{\"version\":%d,\"contenu\":\"La garantie couvre le câble.\",\"noteInterne\":false}".formatted(note.get("version").asLong()))
                .andExpect(status().isOk());
        assertThat(mailpit.compterApresDelai(email)).isEqualTo(dejaRecus + 1);
        var recu = mailpit.dernier(email);
        assertThat(recu.sujet()).contains("après-vente").contains(d.get("commandeNumero").asString());
        assertThat(recu.html()).contains("La garantie couvre le câble.").doesNotContain("NOTE-SECRETE");
        assertThat(recu.texte()).doesNotContain("NOTE-SECRETE");
    }

    @Test
    void sansEmailLaReponseVisibleEstEnvoyeeParMessageCourtAuTelephone() throws Exception {
        String admin = equipe(Role.SERVICE_CLIENT);
        String tel = telephone();
        VarianteProduit variante = variante(100_000, 10);
        JsonNode cmd = corps(commander(panierAvec(variante, 1), null, cle(), requete(tel, "A_LA_LIVRAISON", 102_000, "Awa Diop", null))
                .andExpect(status().isCreated()));
        long commande = jdbc.sql("select id from commande where numero = :n").param("n", cmd.get("numero").asString()).query(Long.class).single();
        jdbc.sql("update commande set statut = 'LIVREE' where id = :id").param("id", commande).update();
        JsonNode d = corps(appel(post("/api/admin/sav"), admin,
                "{\"commandeId\":%d,\"motif\":\"GARANTIE\",\"description\":\"Question\"}".formatted(commande)).andExpect(status().isCreated()));
        String longue = "Merci de passer à la boutique avec la facture. " + "x".repeat(400);
        appel(post("/api/admin/sav/" + d.get("id").asLong() + "/messages"), admin,
                "{\"version\":%d,\"contenu\":\"%s\",\"noteInterne\":false}".formatted(d.get("version").asLong(), longue)).andExpect(status().isOk());
        FauxNotificationClient.Envoi envoi = null;
        for (int i = 0; i < 100 && envoi == null; i++) {
            envoi = notifications.envois().stream().filter(e -> e.telephone().equals("+221" + tel) && e.message().contains("après-vente"))
                    .findFirst().orElse(null);
            if (envoi == null) {
                Thread.sleep(100);
            }
        }
        assertThat(envoi).isNotNull();
        assertThat(envoi.message()).contains(cmd.get("numero").asString()).contains("Merci de passer").hasSizeLessThan(450).endsWith("…");
    }

    @Test
    void uneNoteInterneNEnvoieRienParMessageCourt() throws Exception {
        String admin = equipe(Role.SERVICE_CLIENT);
        long[] c = commandeAvecStatut("LIVREE");
        String tel = jdbc.sql("select telephone_client from commande where id = :id").param("id", c[0]).query(String.class).single();
        JsonNode d = corps(appel(post("/api/admin/sav"), admin,
                "{\"commandeId\":%d,\"motif\":\"GARANTIE\",\"description\":\"Question\"}".formatted(c[0])).andExpect(status().isCreated()));
        long avant = notifications.envois().stream().filter(e -> e.telephone().equals(tel) && e.message().contains("après-vente")).count();
        appel(post("/api/admin/sav/" + d.get("id").asLong() + "/messages"), admin,
                "{\"version\":%d,\"contenu\":\"Interne\",\"noteInterne\":true}".formatted(d.get("version").asLong())).andExpect(status().isOk());
        Thread.sleep(1000);
        assertThat(notifications.envois().stream().filter(e -> e.telephone().equals(tel) && e.message().contains("après-vente")).count()).isEqualTo(avant);
    }

    @Test
    void uneEquipeRetireUnePhotoQuiEstJournaliseeEtSupprimeeDuStockage() throws Exception {
        String admin = equipe(Role.SERVICE_CLIENT);
        long[] c = commandeAvecStatut("LIVREE");
        long id = corps(appel(post("/api/admin/sav"), admin,
                "{\"commandeId\":%d,\"motif\":\"NON_CONFORME\",\"description\":\"Mauvaise couleur\"}".formatted(c[0])).andExpect(status().isCreated()))
                .get("id").asLong();
        byte[] image = ImagesDeTest.image("png", 900, 600);
        String premiere = corps(envoyerPhoto(id, admin, image).andExpect(status().isCreated())).get("url").asString();
        String seconde = corps(envoyerPhoto(id, admin, image).andExpect(status().isCreated())).get("url").asString();
        String identifiant = jdbc.sql("select photos_id_public ->> 0 from demande_sav where id = :id").param("id", id).query(String.class).single();
        assertThat(identifiant).isNotBlank();
        long journalAvant = journal("SAV_PHOTO_RETIREE");

        appel(delete("/api/admin/sav/" + id + "/photos").param("url", "https://exemple.sn/inconnue.png"), admin, null)
                .andExpect(status().isNotFound());
        appel(delete("/api/admin/sav/" + id + "/photos").param("url", premiere), admin, null)
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1));
        JsonNode restante = corps(appel(get("/api/admin/sav/" + id), admin, null));
        assertThat(restante.get("photos")).hasSize(1);
        assertThat(restante.get("photos").get(0).asString()).isEqualTo(seconde);
        assertThat(journal("SAV_PHOTO_RETIREE")).isEqualTo(journalAvant + 1);
        // Le fichier est supprimé du stockage après la validation de la transaction
        for (int i = 0; i < 50 && !stockage.suppressions().contains(identifiant); i++) {
            Thread.sleep(100);
        }
        assertThat(stockage.suppressions()).contains(identifiant);
    }

    @Test
    void laRechercheDeCommandeTrouveParNumeroParTelephoneEtSignaleLesNonEligibles() throws Exception {
        String admin = equipe(Role.SERVICE_CLIENT);
        String tel = telephone();
        VarianteProduit variante = variante(100_000, 10);
        JsonNode livree = corps(commander(panierAvec(variante, 1), null, cle(), requete(tel, "A_LA_LIVRAISON", 102_000)).andExpect(status().isCreated()));
        String numero = livree.get("numero").asString();
        // Encore en attente de confirmation : proposée, mais non éligible
        JsonNode parNumero = corps(appel(get("/api/admin/sav/commandes").param("q", numero.toLowerCase()), admin, null).andExpect(status().isOk()));
        assertThat(parNumero).hasSize(1);
        assertThat(parNumero.get(0).get("eligible").asBoolean()).isFalse();
        assertThat(parNumero.get(0).get("lignes")).hasSize(1);

        jdbc.sql("update commande set statut = 'EXPEDIEE' where numero = :n").param("n", numero).update();
        // Par téléphone, avec indicatif et espaces
        String saisi = "+221 " + tel.substring(0, 2) + " " + tel.substring(2, 5) + " " + tel.substring(5);
        JsonNode parTel = corps(appel(get("/api/admin/sav/commandes").param("q", saisi), admin, null).andExpect(status().isOk()));
        assertThat(parTel).hasSize(1);
        assertThat(parTel.get(0).get("numero").asString()).isEqualTo(numero);
        assertThat(parTel.get(0).get("eligible").asBoolean()).isTrue();

        appel(get("/api/admin/sav/commandes").param("q", "ab"), admin, null).andExpect(status().isBadRequest());
        // Un joker dans la saisie n'élargit pas la recherche
        assertThat(corps(appel(get("/api/admin/sav/commandes").param("q", "%%%"), admin, null).andExpect(status().isOk()))).isEmpty();
        appel(get("/api/admin/sav/commandes").param("q", numero), equipe(Role.GESTIONNAIRE_STOCK), null).andExpect(status().isForbidden());
    }

    // ------------------------------------------------------------------------------------------ conversions

    @Test
    void leJournalDesConversionsSeLitSansRienModifier() throws Exception {
        String admin = equipe(Role.ADMIN);
        long[] c = commandeAvecStatut("PAYEE");
        String idEvenement = "evt-" + COMPTEUR.incrementAndGet();
        jdbc.sql("insert into journal_conversion (commande_id, plateforme, evenement, id_evenement, statut, reponse, nombre_tentatives) "
                        + "values (:c, 'META', 'Purchase', :e, 'ECHOUEE', :r, 3)")
                .param("c", c[0]).param("e", idEvenement).param("r", "x".repeat(900)).update();

        JsonNode page = corps(appel(get("/api/admin/conversions?statut=ECHOUEE&plateforme=META&taille=100"), admin, null).andExpect(status().isOk()));
        JsonNode ligne = null;
        for (JsonNode l : page.get("elements")) {
            if (l.get("idEvenement").asString().equals(idEvenement)) {
                ligne = l;
            }
        }
        assertThat(ligne).isNotNull();
        assertThat(ligne.get("nombreTentatives").asInt()).isEqualTo(3);
        assertThat(ligne.get("reponse").asString()).hasSize(501).endsWith("…");
        assertThat(page.get("resume").get("echouees").asLong()).isPositive();

        appel(get("/api/admin/conversions?statut=BIZARRE"), admin, null).andExpect(status().isBadRequest());
        appel(post("/api/admin/conversions"), admin, "{}").andExpect(status().isMethodNotAllowed());
        appel(delete("/api/admin/conversions/1"), admin, null).andExpect(status().is4xxClientError());
    }
}
