package sn.boutique.pack.service;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.administration.journal.JournalAdministration;
import sn.boutique.catalogue.depot.HistoriqueSlugDepot;
import sn.boutique.catalogue.depot.VarianteProduitDepot;
import sn.boutique.catalogue.evenement.DonneesPubliquesModifiees;
import sn.boutique.catalogue.modele.TypeEntiteSlug;
import sn.boutique.catalogue.modele.VarianteProduit;
import sn.boutique.catalogue.service.GestionSlugs;
import sn.boutique.installation.depot.PrestationDepot;
import sn.boutique.installation.modele.Prestation;
import sn.boutique.media.MediaRetire;
import sn.boutique.media.StockageMedia;
import sn.boutique.noyau.erreur.ConflitException;
import sn.boutique.noyau.erreur.RegleMetierException;
import sn.boutique.noyau.erreur.RessourceIntrouvableException;
import sn.boutique.noyau.texte.Slugs;
import sn.boutique.pack.depot.PackDepot;
import sn.boutique.pack.dto.PackAdmin;
import sn.boutique.pack.modele.ElementPack;
import sn.boutique.pack.modele.Pack;
import sn.boutique.pack.modele.PhotoPack;

/** Création, modification, désactivation et suppression des packs (docs/decisions/0018 §8). */
@Service
@RequiredArgsConstructor
public class PackAdminService {

    private static final Pattern FORME_SKU = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._-]{0,49}$");

    private final PackDepot depot;
    private final VarianteProduitDepot varianteDepot;
    private final PrestationDepot prestationDepot;
    private final HistoriqueSlugDepot historiqueDepot;
    private final GestionSlugs slugs;
    private final JournalAdministration journal;
    private final ApplicationEventPublisher evenements;
    private final JdbcClient jdbc;
    private final Clock horloge;

    @Transactional(readOnly = true)
    public List<PackAdmin.Ligne> lister() {
        return depot.findAllByOrderByNomAsc().stream().map(p -> {
            EtatPack etat = EtatPack.de(p, horloge.instant());
            EtatPack.Image image = EtatPack.image(p);
            return new PackAdmin.Ligne(p.getId(), p.getNom(), p.getSlug(), p.getSku(), p.getPrix(), etat.prixSepare(),
                    etat.economie(), etat.stock(), p.isActif(), etat.visible(), etat.disponible(), p.avecInstallation(),
                    vendus(p.getId()), p.getDateDebut(), p.getDateFin(), image == null ? null : image.url());
        }).toList();
    }

    @Transactional(readOnly = true)
    public PackAdmin.Detail lire(long id) {
        return detail(trouver(id));
    }

    @Transactional
    public PackAdmin.Detail creer(PackAdmin.Requete requete) {
        List<Composant> composants = composants(requete.elements());
        String slug = slug(requete, null);
        String sku = sku(requete.sku(), null);
        Pack pack = new Pack(requete.nom().strip(), slug, sku, requete.prix());
        appliquer(pack, requete, composants);
        depot.saveAndFlush(pack);
        journal.enregistrer("PACK_CREE", "Pack", pack.getId(), null, valeurs(pack));
        publier(pack.getId());
        return detail(pack);
    }

    @Transactional
    public PackAdmin.Detail modifier(long id, PackAdmin.Requete requete) {
        Pack pack = trouver(id);
        if (requete.version() == null || requete.version() != pack.getVersion()) {
            throw new ConflitException("VERSION_PERIMEE",
                    "Ce pack a été modifié entre-temps : rechargez la page avant d'enregistrer.");
        }
        List<Composant> composants = composants(requete.elements());
        Map<String, Object> avant = valeurs(pack);
        boolean actifAvant = pack.isActif();
        String slug = slug(requete, pack);
        if (!slug.equals(pack.getSlug())) {
            slugs.enregistrerChangement(TypeEntiteSlug.PACK, id, pack.getSlug(), slug);
            pack.setSlug(slug);
        }
        pack.setSku(sku(requete.sku(), pack));
        pack.setNom(requete.nom().strip());
        pack.setPrix(requete.prix());
        // La composition est remplacée en entier : les commandes passées gardent leurs lignes figées
        pack.getElements().clear();
        depot.flush();
        appliquer(pack, requete, composants);
        depot.saveAndFlush(pack);
        String action = actifAvant && !pack.isActif() ? "PACK_DESACTIVE"
                : !actifAvant && pack.isActif() ? "PACK_REACTIVE" : "PACK_MODIFIE";
        journal.enregistrer(action, "Pack", id, avant, valeurs(pack));
        publier(id);
        return detail(pack);
    }

    @Transactional
    public void supprimer(long id) {
        Pack pack = trouver(id);
        if (commandes(id) > 0) {
            throw new ConflitException("PACK_VENDU",
                    "Ce pack a déjà été commandé : il ne peut plus être supprimé. Désactivez-le : il ne sera plus proposé, "
                            + "et les commandes et factures existantes gardent leur composition.");
        }
        Map<String, Object> avant = valeurs(pack);
        for (PhotoPack photo : pack.getPhotos()) {
            retirerFichier(photo, "suppression du pack " + pack.getSlug());
        }
        depot.delete(pack);
        historiqueDepot.deleteByTypeEntiteAndEntiteId(TypeEntiteSlug.PACK, id);
        depot.flush();
        journal.enregistrer("PACK_SUPPRIME", "Pack", id, avant, null);
        publier(id);
    }

    @Transactional(readOnly = true)
    public PackAdmin.Apercu apercu(PackAdmin.ApercuRequete requete) {
        Pack essai = new Pack("aperçu", "apercu", "APERCU", requete.prix());
        composants(requete.elements()).forEach(c -> c.ajouterA(essai));
        return apercu(essai);
    }

    /** Variantes correspondant à la recherche, puis les prestations actives. */
    @Transactional(readOnly = true)
    public List<PackAdmin.Choix> choix(String recherche) {
        List<PackAdmin.Choix> choix = new ArrayList<>();
        String q = recherche == null ? "" : recherche.strip();
        if (q.length() >= 2) {
            String motif = "%" + q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
            choix.addAll(jdbc.sql("""
                            select v.id, p.nom || case when coalesce(v.libelle, '') = '' then '' else ' – ' || v.libelle end,
                                   v.sku, v.prix, v.stock
                              from variante_produit v join produit p on p.id = v.produit_id
                             where v.actif and p.date_retrait is null
                               and (sans_accents(lower(p.nom)) like sans_accents(lower(:motif)) or lower(v.sku) like lower(:motif))
                             order by p.nom, v.libelle, v.id limit 20""")
                    .param("motif", motif)
                    .query((rs, i) -> new PackAdmin.Choix(rs.getLong(1), null, rs.getString(2), rs.getString(3),
                            rs.getLong(4), rs.getInt(5)))
                    .list());
        }
        prestationDepot.findAll().stream().filter(Prestation::isActif)
                .sorted(Comparator.comparing(Prestation::getNom))
                .forEach(p -> choix.add(new PackAdmin.Choix(null, p.getId(), p.getNom(), p.getCode(), p.getPrix(), null)));
        return choix;
    }

    // ------------------------------------------------------------------ règles

    private record Composant(VarianteProduit variante, Prestation prestation, int quantite) {

        void ajouterA(Pack pack) {
            if (variante != null) {
                pack.ajouter(variante, quantite);
            } else {
                pack.ajouter(prestation, quantite);
            }
        }
    }

    private List<Composant> composants(List<PackAdmin.ElementRequete> demandes) {
        List<Composant> composants = new ArrayList<>();
        Set<String> vus = new HashSet<>();
        for (PackAdmin.ElementRequete e : demandes) {
            if ((e.varianteId() == null) == (e.prestationId() == null)) {
                throw new RegleMetierException("ELEMENT_INVALIDE", "Chaque élément est un produit ou une prestation.");
            }
            if (!vus.add(e.varianteId() != null ? "v" + e.varianteId() : "p" + e.prestationId())) {
                throw new RegleMetierException("ELEMENT_EN_DOUBLE",
                        "Un même élément est cité deux fois : indiquez sa quantité sur une seule ligne.");
            }
            if (e.varianteId() != null) {
                composants.add(new Composant(varianteDepot.findById(e.varianteId())
                        .orElseThrow(() -> new RessourceIntrouvableException("Variante", e.varianteId())), null, e.quantite()));
            } else {
                composants.add(new Composant(null, prestationDepot.findById(e.prestationId())
                        .orElseThrow(() -> new RessourceIntrouvableException("Prestation", e.prestationId())), e.quantite()));
            }
        }
        if (composants.stream().noneMatch(c -> c.variante() != null)) {
            throw new RegleMetierException("PACK_SANS_PRODUIT", "Un pack contient au moins un produit.");
        }
        return composants;
    }

    private void appliquer(Pack pack, PackAdmin.Requete r, List<Composant> composants) {
        if (r.dateDebut() != null && r.dateFin() != null && !r.dateFin().isAfter(r.dateDebut())) {
            throw new RegleMetierException("DATES_INVALIDES", "La fin doit être après le début.");
        }
        pack.setDescriptionCourte(vide(r.descriptionCourte()));
        pack.setDescription(vide(r.description()));
        pack.setDateDebut(r.dateDebut());
        pack.setDateFin(r.dateFin());
        pack.setDureeCreneaux(r.dureeCreneaux());
        pack.setMetaTitre(vide(r.metaTitre()));
        pack.setMetaDescription(vide(r.metaDescription()));
        composants.forEach(c -> c.ajouterA(pack));
        verifierInstallationObligatoire(composants);
        if (r.actif() && !pack.getElements().stream().allMatch(ElementPack::actif)) {
            throw new RegleMetierException("ELEMENT_INACTIF",
                    "Un élément du pack n'est pas en vente (produit masqué ou retiré, variante ou prestation désactivée) : "
                            + "réactivez-le ou retirez-le avant de publier le pack.");
        }
        pack.setActif(r.actif());
    }

    /** Un produit à installation obligatoire n'entre dans un pack qu'avec sa prestation, en même quantité au moins. */
    private static void verifierInstallationObligatoire(List<Composant> composants) {
        Map<Prestation, Integer> exigees = new LinkedHashMap<>();
        composants.stream().filter(c -> c.variante() != null).forEach(c -> {
            var produit = c.variante().getProduit();
            // La prestation de la variante (sa puissance), sinon celle du produit
            var prestation = c.variante().prestationActive();
            if (produit.isInstallationObligatoire() && prestation != null) {
                exigees.merge(prestation, c.quantite(), Integer::sum);
            }
        });
        exigees.forEach((prestation, quantite) -> {
            int presente = composants.stream().filter(c -> prestation.equals(c.prestation()))
                    .mapToInt(Composant::quantite).sum();
            if (presente < quantite) {
                throw new RegleMetierException("INSTALLATION_OBLIGATOIRE",
                        "L'installation est obligatoire pour un produit du pack : ajoutez « %s » en quantité %d."
                                .formatted(prestation.getNom(), quantite));
            }
        });
    }

    private String slug(PackAdmin.Requete r, Pack courant) {
        String saisi = r.slug() == null ? "" : r.slug().strip();
        String slug = Slugs.depuis(saisi.isEmpty() ? (courant == null ? r.nom() : courant.getSlug()) : saisi, 220);
        if (slug.isEmpty()) {
            throw new RegleMetierException("SLUG_INVALIDE", "L'adresse du pack doit contenir des lettres ou des chiffres.");
        }
        slugs.verifierLibre(TypeEntiteSlug.PACK, slug, courant == null ? null : courant.getId(),
                depot.findBySlug(slug).map(Pack::getId), "un autre pack");
        return slug;
    }

    private String sku(String saisie, Pack courant) {
        String sku = saisie.strip();
        if (courant != null && sku.equals(courant.getSku())) {
            return sku;
        }
        if (courant != null && (courant.isActif() || commandes(courant.getId()) > 0)) {
            throw new RegleMetierException("SKU_FIGE",
                    "La référence « %s » ne peut plus changer : ce pack est publié ou déjà commandé.".formatted(courant.getSku()));
        }
        if (!FORME_SKU.matcher(sku).matches()) {
            throw new RegleMetierException("SKU_INVALIDE",
                    "La référence : 50 caractères au plus, lettres, chiffres, points, tirets et soulignés.");
        }
        boolean variante = jdbc.sql("select exists(select 1 from variante_produit where lower(sku) = lower(:sku))")
                .param("sku", sku).query(Boolean.class).single();
        if (variante || depot.existsBySkuIgnoreCase(sku)) {
            throw new ConflitException("SKU_DEJA_UTILISE", "La référence « " + sku + " » est déjà utilisée.");
        }
        return sku;
    }

    // ------------------------------------------------------------------ présentation

    Pack trouver(long id) {
        return depot.findById(id).orElseThrow(() -> new RessourceIntrouvableException("Pack", id));
    }

    PackAdmin.Detail detail(Pack p) {
        List<PackAdmin.Element> elements = p.elementsOrdonnes().stream().map(e -> e.estProduit()
                ? new PackAdmin.Element(e.getVariante().getId(), null, e.getQuantite(), nom(e), e.getVariante().getSku(),
                e.prixUnitaire(), e.getVariante().getStock(), e.actif())
                : new PackAdmin.Element(null, e.getPrestation().getId(), e.getQuantite(), nom(e),
                e.getPrestation().getCode(), e.prixUnitaire(), null, e.actif())).toList();
        return new PackAdmin.Detail(p.getId(), p.getVersion(), p.getNom(), p.getSlug(), p.getSku(),
                p.getDescriptionCourte(), p.getDescription(), p.getPrix(), p.isActif(), p.getDateDebut(), p.getDateFin(),
                p.getDureeCreneaux(), p.getMetaTitre(), p.getMetaDescription(), elements,
                p.getPhotos().stream().sorted(Comparator.comparingInt(PhotoPack::getPosition))
                        .map(f -> new PackAdmin.Photo(f.getId(), f.getUrl(), f.getTexteAlternatif())).toList(),
                apercu(p), commandes(p.getId()));
    }

    private PackAdmin.Apercu apercu(Pack pack) {
        List<ElementPack> ordonnes = pack.elementsOrdonnes();
        List<PackAdmin.LigneApercu> lignes = VentilationPack.ventiler(pack.getPrix(), EtatPack.elements(pack), 1).stream()
                .map(part -> {
                    ElementPack e = ordonnes.get(part.element());
                    return new PackAdmin.LigneApercu(nom(e), part.quantite(), e.prixUnitaire(), part.prixUnitaire(),
                            part.prixUnitaire() * part.quantite(), !e.estProduit());
                }).toList();
        EtatPack etat = EtatPack.de(pack, horloge.instant());
        return new PackAdmin.Apercu(lignes, etat.prixSepare(), etat.economie(), etat.stock());
    }

    private static String nom(ElementPack e) {
        if (!e.estProduit()) {
            return e.getPrestation().libelleFacture();
        }
        String libelle = e.getVariante().getLibelle();
        String nom = e.getVariante().getProduit().getNom();
        return libelle == null || libelle.isBlank() ? nom : nom + " – " + libelle;
    }

    private long commandes(long id) {
        return jdbc.sql("select count(*) from pack_commande where pack_id = :id").param("id", id).query(Long.class).single();
    }

    /** Packs vendus : ceux des commandes facturées (même règle que les ventes par produit). */
    private long vendus(long id) {
        return jdbc.sql("""
                        select coalesce(sum(k.quantite), 0) from pack_commande k
                         where k.pack_id = :id
                           and exists (select 1 from facture f where f.commande_id = k.commande_id and not f.complementaire)""")
                .param("id", id).query(Long.class).single();
    }

    void retirerFichier(PhotoPack photo, String origine) {
        if (photo.getIdPublic() != null) {
            evenements.publishEvent(new MediaRetire(photo.getIdPublic(), StockageMedia.TypeRessource.IMAGE, origine));
        }
    }

    void publier(long id) {
        evenements.publishEvent(new DonneesPubliquesModifiees("pack " + id));
    }

    private static Map<String, Object> valeurs(Pack p) {
        Map<String, Object> valeurs = new LinkedHashMap<>();
        valeurs.put("nom", p.getNom());
        valeurs.put("slug", p.getSlug());
        valeurs.put("sku", p.getSku());
        valeurs.put("prix", p.getPrix());
        valeurs.put("actif", p.isActif());
        valeurs.put("dateDebut", Objects.toString(p.getDateDebut(), null));
        valeurs.put("dateFin", Objects.toString(p.getDateFin(), null));
        valeurs.put("elements", p.getElements().stream()
                .map(e -> e.getQuantite() + " × " + (e.estProduit() ? e.getVariante().getSku() : e.getPrestation().getCode()))
                .toList());
        return valeurs;
    }

    private static String vide(String texte) {
        return Optional.ofNullable(texte).map(String::strip).filter(t -> !t.isEmpty()).orElse(null);
    }
}
