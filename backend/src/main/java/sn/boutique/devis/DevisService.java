package sn.boutique.devis;

import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.administration.journal.JournalAdministration;
import sn.boutique.commande.facture.CalculFacture;
import sn.boutique.commande.facture.CompteurDocumentService;
import sn.boutique.commande.facture.PieceImprimable;
import sn.boutique.commande.facture.RenduPdfService;
import sn.boutique.commande.facture.TypeDocument;
import sn.boutique.commande.modele.TypeLigneCommande;
import sn.boutique.noyau.erreur.ConflitException;
import sn.boutique.noyau.erreur.RegleMetierException;
import sn.boutique.noyau.erreur.RessourceIntrouvableException;
import sn.boutique.noyau.telephone.TelephoneSenegal;
import sn.boutique.noyau.telephone.TelephoneSenegalais;

/**
 * Devis côté équipe : saisie, versions, duplication, envoi, PDF et statistiques (ADR 0019). Libellés, prix et TVA sont
 * copiés sur le devis : rien ne bouge quand le catalogue change.
 */
@Service
@RequiredArgsConstructor
public class DevisService {

    public record LigneSaisie(@NotNull TypeLigneCommande type, Long varianteId, Long prestationId, Long supplementId,
                              @Size(max = 200) String designation, @Min(0) @Max(100_000_000) Long prixUnitaire,
                              @Min(1) @Max(10_000) int quantite) {
    }

    public record Saisie(
            Long demandeId,
            @NotBlank @Size(max = 120) String nom,
            @NotBlank @TelephoneSenegalais String telephone,
            @Email @Size(max = 254) String email,
            @NotNull Long zoneId,
            @NotBlank @Size(max = 80) String ville,
            @NotBlank @Size(max = 80) String quartier,
            @Size(max = 255) String adresse,
            @NotBlank @Size(max = 200) String objet,
            @Min(0) long remise,
            @Min(0) @Max(100) Integer acomptePourcent,
            @Min(1) @Max(365) Integer validiteJours,
            @Size(max = 2000) String conditions,
            @Min(1) @Max(20) int dureeCreneaux,
            @NotEmpty @Size(max = 60) List<@Valid LigneSaisie> lignes) {
    }

    public record Ligne(int rang, TypeLigneCommande type, Long varianteId, Long prestationId, Long supplementId, String code,
                        String designation, String libelleVariante, long prixUnitaire, int quantite, long total) {
    }

    public record Version(long id, String numero, String statut, boolean remplace, long total) {
    }

    public record Vue(long id, String numero, int numeroVersion, Long demandeId, String statut, boolean remplace, String nom,
                      String telephone, String email, long zoneId, String zone, String ville, String quartier, String adresse,
                      String objet, long remise, long total, int acomptePourcent, long acompte, int validiteJours,
                      String conditions, int dureeCreneaux, Instant envoyeLe, LocalDate valableJusqua, Instant reponduLe,
                      String signataire, String motifRefus, String commandeNumero, String lien, List<Ligne> lignes,
                      List<Version> versions) {
    }

    public record Resume(long id, String numero, String statut, boolean remplace, String nom, String objet, long total,
                         LocalDate valableJusqua, Instant date) {
    }

    /** @param tauxAcceptation en pour cent des devis qui ont reçu une réponse ou expiré ; absent s'il n'y en a pas */
    public record Statistiques(long envoyes, long acceptes, Integer tauxAcceptation, long montantMoyen,
                               Long delaiReponseHeures) {
    }

    public record Choix(String type, long id, String nom, String code, long prix, Integer stock) {
    }

    public record DevisEnvoye(long devisId) {
    }

    private final JdbcClient jdbc;
    private final CompteurDocumentService compteur;
    private final ReglageDevisService reglages;
    private final RenduPdfService rendu;
    private final LienDevis liens;
    private final JournalAdministration journal;
    private final ApplicationEventPublisher evenements;
    private final Clock horloge;

    // ------------------------------------------------------------------------------------------ saisie

    @Transactional
    public long creer(Saisie saisie) {
        return inserer(compteur.prochainNumero(TypeDocument.DEVIS), 1, saisie);
    }

    /**
     * Un brouillon se modifie en place. Un devis déjà envoyé ne change jamais : la modification crée la version suivante,
     * et la précédente ne peut plus être acceptée.
     */
    @Transactional
    public long modifier(long id, Saisie saisie) {
        Etat etat = verrouiller(id);
        if (etat.remplace()) {
            throw new ConflitException("DEVIS_REMPLACE", "Une version plus récente existe : modifiez-la.");
        }
        if ("ACCEPTE".equals(etat.statut())) {
            throw new ConflitException("DEVIS_ACCEPTE", "Un devis accepté ne se modifie plus. Dupliquez-le.");
        }
        if ("BROUILLON".equals(etat.statut())) {
            Mentions mentions = mentions();
            Prepare p = preparer(saisie);
            jdbc.sql("""
                            update devis set nom_client = :nom, telephone_client = :tel, email_client = :email, zone_id = :zone,
                                   ville = :ville, quartier = :quartier, adresse_ligne = :adresse, objet = :objet, remise = :remise,
                                   total = :total, acompte_pourcent = :acompte, validite_jours = :validite, conditions = :conditions,
                                   duree_creneaux = :duree, regime_tva = :regime, taux_tva_bp = :taux, date_modification = :m,
                                   version = version + 1
                             where id = :id
                            """)
                    .params(p.parametres()).param("regime", mentions.regime()).param("taux", mentions.taux())
                    .param("m", maintenant()).param("id", id).update();
            jdbc.sql("delete from ligne_devis where devis_id = :id").param("id", id).update();
            ecrireLignes(id, p.lignes());
            return id;
        }
        long nouvelle = inserer(etat.numero(), etat.numeroVersion() + 1,
                new Saisie(etat.demandeId(), saisie.nom(), saisie.telephone(), saisie.email(), saisie.zoneId(), saisie.ville(),
                        saisie.quartier(), saisie.adresse(), saisie.objet(), saisie.remise(), saisie.acomptePourcent(),
                        saisie.validiteJours(), saisie.conditions(), saisie.dureeCreneaux(), saisie.lignes()));
        jdbc.sql("update devis set remplace_le = :m, date_modification = :m, version = version + 1 where id = :id")
                .param("m", maintenant()).param("id", id).update();
        return nouvelle;
    }

    /** Copie d'un devis sous un nouveau numéro, en brouillon, sans lien avec la demande d'origine. */
    @Transactional
    public long dupliquer(long id) {
        Vue v = fiche(id);
        return creer(new Saisie(null, v.nom(), v.telephone(), v.email(), v.zoneId(), v.ville(), v.quartier(), v.adresse(),
                v.objet(), v.remise(), v.acomptePourcent(), v.validiteJours(), v.conditions(), v.dureeCreneaux(),
                v.lignes().stream().map(l -> new LigneSaisie(l.type(), l.varianteId(), l.prestationId(), l.supplementId(),
                        l.designation(), l.prixUnitaire(), l.quantite())).toList()));
    }

    /** Envoi (ou nouvel envoi) au client : la validité court à partir du premier envoi. */
    @Transactional
    public Vue envoyer(long id) {
        Etat etat = verrouiller(id);
        if (etat.remplace() || !("BROUILLON".equals(etat.statut()) || "ENVOYE".equals(etat.statut()))) {
            throw new ConflitException("STATUT_INVALIDE", "Ce devis ne peut plus être envoyé.");
        }
        if ("BROUILLON".equals(etat.statut())) {
            LocalDate jusqua = aujourdhui().plusDays(etat.validiteJours());
            jdbc.sql("""
                            update devis set statut = 'ENVOYE', envoye_le = :m, valable_jusqua = :j, date_modification = :m,
                                   version = version + 1
                             where id = :id
                            """)
                    .param("m", maintenant()).param("j", Date.valueOf(jusqua)).param("id", id).update();
            statutDemande(etat.demandeId(), "DEVIS_ENVOYE");
        }
        journal.enregistrer("DEVIS_ENVOYE", "Devis", id, null, null);
        evenements.publishEvent(new DevisEnvoye(id));
        return fiche(id);
    }

    // ------------------------------------------------------------------------------------------ lecture

    @Transactional(readOnly = true)
    public List<Resume> lister(String statut) {
        return jdbc.sql("""
                        select id, numero, numero_version, statut, remplace_le is not null, nom_client, objet, total,
                               valable_jusqua, date_creation
                          from devis
                         where cast(:s as varchar) is null or statut = :s
                         order by date_creation desc, id desc limit 200
                        """)
                .param("s", statut == null || statut.isBlank() ? null : statut)
                .query((rs, i) -> new Resume(rs.getLong(1), numeroAffiche(rs.getString(2), rs.getInt(3)), rs.getString(4),
                        rs.getBoolean(5), rs.getString(6), rs.getString(7), rs.getLong(8), jour(rs, 9), instant(rs, 10)))
                .list();
    }

    @Transactional(readOnly = true)
    public Vue fiche(long id) {
        List<Ligne> lignes = lignes(id);
        return jdbc.sql("""
                        select d.*, z.nom as zone_nom, c.numero as commande_numero
                          from devis d join zone_livraison z on z.id = d.zone_id left join commande c on c.id = d.commande_id
                         where d.id = :id
                        """)
                .param("id", id)
                .query((rs, i) -> {
                    String numero = rs.getString("numero");
                    String statut = rs.getString("statut");
                    long total = rs.getLong("total");
                    int pourcent = rs.getInt("acompte_pourcent");
                    List<Version> versions = jdbc.sql("""
                                    select id, numero_version, statut, remplace_le is not null, total from devis
                                     where numero = :n order by numero_version
                                    """).param("n", numero)
                            .query((v, j) -> new Version(v.getLong(1), numeroAffiche(numero, v.getInt(2)), v.getString(3),
                                    v.getBoolean(4), v.getLong(5)))
                            .list();
                    Date jusqua = rs.getDate("valable_jusqua");
                    return new Vue(id, numeroAffiche(numero, rs.getInt("numero_version")), rs.getInt("numero_version"),
                            rs.getObject("demande_id", Long.class), statut, rs.getObject("remplace_le") != null,
                            rs.getString("nom_client"), rs.getString("telephone_client"), rs.getString("email_client"),
                            rs.getLong("zone_id"), rs.getString("zone_nom"), rs.getString("ville"), rs.getString("quartier"),
                            rs.getString("adresse_ligne"), rs.getString("objet"), rs.getLong("remise"), total, pourcent,
                            acompte(total, pourcent), rs.getInt("validite_jours"), rs.getString("conditions"),
                            rs.getInt("duree_creneaux"), instantOuNul(rs, "envoye_le"), jusqua == null ? null : jusqua.toLocalDate(),
                            instantOuNul(rs, "repondu_le"), rs.getString("signataire"), rs.getString("motif_refus"),
                            rs.getString("commande_numero"), "BROUILLON".equals(statut) ? null : liens.url(id), lignes, versions);
                })
                .optional().orElseThrow(() -> new RessourceIntrouvableException("Devis", id));
    }

    private List<Ligne> lignes(long devisId) {
        return jdbc.sql("""
                        select rang, type, variante_id, prestation_id, supplement_id, code, designation, libelle_variante,
                               prix_unitaire, quantite from ligne_devis where devis_id = :id order by rang
                        """)
                .param("id", devisId)
                .query((rs, i) -> new Ligne(rs.getInt(1), TypeLigneCommande.valueOf(rs.getString(2)), rs.getObject(3, Long.class),
                        rs.getObject(4, Long.class), rs.getObject(5, Long.class), rs.getString(6), rs.getString(7),
                        rs.getString(8), rs.getLong(9), rs.getInt(10), Math.multiplyExact(rs.getLong(9), (long) rs.getInt(10))))
                .list();
    }

    /** Ce qu'on peut mettre sur une ligne : variantes, prestations et suppléments actifs dont le nom contient {@code q}. */
    @Transactional(readOnly = true)
    public List<Choix> choisir(String q) {
        return jdbc.sql("""
                        select 'PRODUIT' as type, v.id, p.nom || case when v.libelle <> '' then ' – ' || v.libelle else '' end,
                               v.sku, v.prix, v.stock
                          from variante_produit v join produit p on p.id = v.produit_id
                         where v.actif and p.date_retrait is null and strpos(lower(p.nom || ' ' || v.sku), :q) > 0
                        union all
                        select 'PRESTATION', id, nom, code, prix, null from prestation where actif and strpos(lower(nom || ' ' || code), :q) > 0
                        union all
                        select 'SUPPLEMENT', id, nom, code, prix, null from supplement where actif and strpos(lower(nom || ' ' || code), :q) > 0
                         order by 3 limit 20
                        """)
                .param("q", q.strip().toLowerCase(java.util.Locale.ROOT))
                .query((rs, i) -> new Choix(rs.getString(1), rs.getLong(2), rs.getString(3), rs.getString(4), rs.getLong(5),
                        rs.getObject(6, Integer.class)))
                .list();
    }

    @Transactional(readOnly = true)
    public List<Resume> deLaDemande(long demandeId) {
        return jdbc.sql("""
                        select id, numero, numero_version, statut, remplace_le is not null, nom_client, objet, total,
                               valable_jusqua, date_creation
                          from devis where demande_id = :d order by date_creation desc, id desc
                        """)
                .param("d", demandeId)
                .query((rs, i) -> new Resume(rs.getLong(1), numeroAffiche(rs.getString(2), rs.getInt(3)), rs.getString(4),
                        rs.getBoolean(5), rs.getString(6), rs.getString(7), rs.getLong(8), jour(rs, 9), instant(rs, 10)))
                .list();
    }

    /** Le devis en PDF, avec les mentions légales des factures, la validité et les conditions de paiement. */
    @Transactional(readOnly = true)
    public byte[] pdf(long id) {
        Vue v = fiche(id);
        record Vendeur(String raisonSociale, String ninea, String rccm, String adresse, String mention) {
        }
        Vendeur vendeur = jdbc.sql("""
                        select facture_raison_sociale, facture_ninea, facture_rccm, facture_adresse_siege, facture_mention_tva
                          from parametres_site where id = 1
                        """)
                .query((rs, i) -> new Vendeur(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5)))
                .single();
        Mentions tva = jdbc.sql("select regime_tva, taux_tva_bp from devis where id = :id").param("id", id)
                .query((rs, i) -> new Mentions(rs.getString(1), rs.getInt(2))).single();
        boolean assujetti = "ASSUJETTI".equals(tva.regime());
        List<Long> bruts = v.lignes().stream().map(Ligne::total).toList();
        long[] remises = CalculFacture.repartir(v.remise(), bruts);
        List<Long> ttc = new ArrayList<>();
        for (int i = 0; i < bruts.size(); i++) {
            ttc.add(bruts.get(i) - remises[i]);
        }
        List<CalculFacture.Part> parts = CalculFacture.extraireTva(ttc, assujetti ? tva.taux() : 0);
        List<PieceImprimable.Ligne> imprimees = new ArrayList<>();
        for (int i = 0; i < ttc.size(); i++) {
            Ligne l = v.lignes().get(i);
            String designation = l.libelleVariante().isBlank() ? l.designation() : l.designation() + " – " + l.libelleVariante();
            // « LIBRE » et « FRAIS » sont des codes internes, pas des références pour le client
            String reference = l.type() == TypeLigneCommande.LIBRE || l.type() == TypeLigneCommande.FRAIS ? "" : l.code();
            imprimees.add(new PieceImprimable.Ligne(reference, designation, l.quantite(), l.prixUnitaire(), remises[i],
                    ttc.get(i), parts.get(i).ht(), parts.get(i).tva()));
        }
        long totalTva = parts.stream().mapToLong(CalculFacture.Part::tva).sum();
        String adresse = String.join(", ", java.util.stream.Stream.of(v.adresse(), v.quartier(), v.ville())
                .filter(s -> s != null && !s.isBlank()).toList());
        var jusqua = v.valableJusqua() != null ? v.valableJusqua() : aujourdhui().plusDays(v.validiteJours());
        return rendu.rendre(new PieceImprimable("Devis", v.numero(), v.envoyeLe() != null ? v.envoyeLe() : horloge.instant(),
                null, null, null,
                new PieceImprimable.Vendeur(vendeur.raisonSociale(), vendeur.ninea(), vendeur.rccm(), vendeur.adresse()),
                new PieceImprimable.Client(v.nom(), v.telephone(), v.email(), adresse), "Acompte puis solde",
                assujetti ? sn.boutique.contenu.modele.RegimeTva.ASSUJETTI : sn.boutique.contenu.modele.RegimeTva.NON_APPLICABLE,
                tva.taux(), vendeur.mention(), imprimees, v.total(), v.total() - totalTva, totalTva,
                new PieceImprimable.Offre(v.objet(), jusqua, v.acomptePourcent(), v.acompte(), v.remise(), v.conditions())));
    }

    @Transactional(readOnly = true)
    public Statistiques statistiques() {
        record Comptes(long envoyes, long acceptes, long repondus, long moyen) {
        }
        Comptes c = jdbc.sql("""
                        select count(*) filter (where statut <> 'BROUILLON'),
                               count(*) filter (where statut = 'ACCEPTE'),
                               count(*) filter (where statut in ('ACCEPTE', 'REFUSE', 'EXPIRE')),
                               coalesce(round(avg(total) filter (where statut <> 'BROUILLON')), 0)
                          from devis where remplace_le is null
                        """)
                .query((rs, i) -> new Comptes(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getLong(4))).single();
        // Délai entre la demande et le premier devis envoyé
        Double heures = jdbc.sql("""
                        select avg(extract(epoch from (t.premier - d.date_creation)) / 3600)
                          from demande_devis d
                          join (select demande_id, min(envoye_le) as premier from devis where envoye_le is not null group by demande_id) t
                            on t.demande_id = d.id
                        """).query((rs, i) -> rs.getObject(1) == null ? null : rs.getDouble(1)).list().getFirst();
        return new Statistiques(c.envoyes(), c.acceptes(),
                c.repondus() == 0 ? null : (int) Math.round(100.0 * c.acceptes() / c.repondus()), c.moyen(),
                heures == null ? null : Math.round(heures));
    }

    // ------------------------------------------------------------------------------------------ interne

    record Etat(long id, String numero, int numeroVersion, Long demandeId, String statut, boolean remplace, int validiteJours,
                LocalDate valableJusqua) {
    }

    Etat verrouiller(long id) {
        return jdbc.sql("""
                        select numero, numero_version, demande_id, statut, remplace_le is not null, validite_jours, valable_jusqua
                          from devis where id = :id for update
                        """)
                .param("id", id)
                .query((rs, i) -> new Etat(id, rs.getString(1), rs.getInt(2), rs.getObject(3, Long.class), rs.getString(4),
                        rs.getBoolean(5), rs.getInt(6), jour(rs, 7)))
                .optional().orElseThrow(() -> new RessourceIntrouvableException("Devis", id));
    }

    void statutDemande(Long demandeId, String statut) {
        if (demandeId != null) {
            jdbc.sql("update demande_devis set statut = :s, date_modification = :m where id = :id")
                    .param("s", statut).param("m", maintenant()).param("id", demandeId).update();
        }
    }

    private record Mentions(String regime, int taux) {
    }

    private Mentions mentions() {
        return jdbc.sql("select facture_regime_tva, facture_taux_tva_bp from parametres_site where id = 1")
                .query((rs, i) -> new Mentions(rs.getString(1), rs.getInt(2))).single();
    }

    private record Prepare(java.util.Map<String, Object> parametres, List<Ligne> lignes) {
    }

    private Prepare preparer(Saisie s) {
        if (jdbc.sql("select count(*) from zone_livraison where id = :z").param("z", s.zoneId()).query(Long.class).single() == 0) {
            throw new RegleMetierException("ZONE_INCONNUE", "Zone inconnue.");
        }
        ReglageDevisService.Reglages defaut = reglages.lire();
        List<Ligne> lignes = new ArrayList<>();
        for (int i = 0; i < s.lignes().size(); i++) {
            lignes.add(figer(i + 1, s.lignes().get(i)));
        }
        long brut = lignes.stream().mapToLong(Ligne::total).sum();
        if (s.remise() > brut) {
            throw new RegleMetierException("REMISE_TROP_GRANDE", "La remise dépasse le total des lignes.");
        }
        var p = new java.util.HashMap<String, Object>();
        p.put("nom", s.nom().strip());
        p.put("tel", TelephoneSenegal.normaliserOuEchouer(s.telephone()));
        p.put("email", net(s.email()));
        p.put("zone", s.zoneId());
        p.put("ville", s.ville().strip());
        p.put("quartier", s.quartier().strip());
        p.put("adresse", net(s.adresse()));
        p.put("objet", s.objet().strip());
        p.put("remise", s.remise());
        p.put("total", brut - s.remise());
        p.put("acompte", s.acomptePourcent() != null ? s.acomptePourcent() : defaut.acomptePourcent());
        p.put("validite", s.validiteJours() != null ? s.validiteJours() : defaut.validiteJours());
        p.put("conditions", net(s.conditions()) != null ? net(s.conditions()) : defaut.conditions());
        p.put("duree", s.dureeCreneaux());
        return new Prepare(p, lignes);
    }

    /** Copie le libellé et le prix du catalogue sur la ligne ; un prix saisi l'emporte. */
    private Ligne figer(int rang, LigneSaisie l) {
        record Source(String code, String designation, String variante, long prix) {
        }
        Source source = switch (l.type()) {
            case PRODUIT -> jdbc.sql("""
                            select v.sku, p.nom, v.libelle, v.prix from variante_produit v join produit p on p.id = v.produit_id
                             where v.id = :id
                            """).param("id", l.varianteId() == null ? -1L : l.varianteId())
                    .query((rs, i) -> new Source(rs.getString(1), rs.getString(2), rs.getString(3), rs.getLong(4)))
                    .optional().orElseThrow(() -> new RegleMetierException("LIGNE_INVALIDE", "Choisissez le produit de la ligne " + rang + "."));
            case PRESTATION, SUPPLEMENT -> {
                boolean prestation = l.type() == TypeLigneCommande.PRESTATION;
                Long reference = prestation ? l.prestationId() : l.supplementId();
                yield jdbc.sql("select code, nom, prix from " + (prestation ? "prestation" : "supplement") + " where id = :id")
                        .param("id", reference == null ? -1L : reference)
                        .query((rs, i) -> new Source(rs.getString(1), rs.getString(2), "", rs.getLong(3)))
                        .optional().orElseThrow(() -> new RegleMetierException("LIGNE_INVALIDE",
                                "Choisissez la prestation ou le supplément de la ligne " + rang + "."));
            }
            case FRAIS, LIBRE -> {
                if (net(l.designation()) == null || l.prixUnitaire() == null) {
                    throw new RegleMetierException("LIGNE_INVALIDE", "Ligne " + rang + " : désignation et prix obligatoires.");
                }
                yield new Source(l.type().name(), net(l.designation()), "", l.prixUnitaire());
            }
        };
        long prix = l.prixUnitaire() != null ? l.prixUnitaire() : source.prix();
        String designation = net(l.designation()) != null ? net(l.designation()) : source.designation();
        return new Ligne(rang, l.type(), l.type() == TypeLigneCommande.PRODUIT ? l.varianteId() : null,
                l.type() == TypeLigneCommande.PRESTATION ? l.prestationId() : null,
                l.type() == TypeLigneCommande.SUPPLEMENT ? l.supplementId() : null, source.code(), designation,
                source.variante(), prix, l.quantite(), Math.multiplyExact(prix, (long) l.quantite()));
    }

    private long inserer(String numero, int version, Saisie s) {
        Mentions mentions = mentions();
        Prepare p = preparer(s);
        long id = jdbc.sql("""
                        insert into devis (numero, numero_version, demande_id, nom_client, telephone_client, email_client, zone_id,
                            ville, quartier, adresse_ligne, objet, remise, total, acompte_pourcent, validite_jours, conditions,
                            duree_creneaux, regime_tva, taux_tva_bp, date_creation, date_modification)
                        values (:numero, :nv, :demande, :nom, :tel, :email, :zone, :ville, :quartier, :adresse, :objet, :remise,
                            :total, :acompte, :validite, :conditions, :duree, :regime, :taux, :m, :m)
                        returning id
                        """)
                .params(p.parametres()).param("numero", numero).param("nv", version).param("demande", s.demandeId())
                .param("regime", mentions.regime()).param("taux", mentions.taux()).param("m", maintenant())
                .query(Long.class).single();
        ecrireLignes(id, p.lignes());
        return id;
    }

    private void ecrireLignes(long devisId, List<Ligne> lignes) {
        for (Ligne l : lignes) {
            jdbc.sql("""
                            insert into ligne_devis (devis_id, rang, type, variante_id, prestation_id, supplement_id, code,
                                designation, libelle_variante, prix_unitaire, quantite)
                            values (:d, :r, :t, :v, :p, :s, :c, :n, :l, :prix, :q)
                            """)
                    .param("d", devisId).param("r", l.rang()).param("t", l.type().name()).param("v", l.varianteId())
                    .param("p", l.prestationId()).param("s", l.supplementId()).param("c", l.code()).param("n", l.designation())
                    .param("l", l.libelleVariante()).param("prix", l.prixUnitaire()).param("q", l.quantite()).update();
        }
    }

    static String numeroAffiche(String numero, int version) {
        return version <= 1 ? numero : numero + "-v" + version;
    }

    static long acompte(long total, int pourcent) {
        return (total * pourcent + 50) / 100;
    }

    LocalDate aujourdhui() {
        return LocalDate.ofInstant(horloge.instant(), sn.boutique.installation.modele.Creneau.DAKAR);
    }

    private static String net(String valeur) {
        return valeur == null || valeur.isBlank() ? null : valeur.strip();
    }

    private static LocalDate jour(ResultSet rs, int colonne) throws SQLException {
        Date d = rs.getDate(colonne);
        return d == null ? null : d.toLocalDate();
    }

    private static Instant instant(ResultSet rs, int colonne) throws SQLException {
        return rs.getObject(colonne, OffsetDateTime.class).toInstant();
    }

    private static Instant instantOuNul(ResultSet rs, String colonne) throws SQLException {
        OffsetDateTime d = rs.getObject(colonne, OffsetDateTime.class);
        return d == null ? null : d.toInstant();
    }

    private OffsetDateTime maintenant() {
        return OffsetDateTime.ofInstant(horloge.instant(), ZoneOffset.UTC);
    }
}
