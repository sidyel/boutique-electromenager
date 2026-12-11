package sn.boutique.pack.modele;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import sn.boutique.catalogue.modele.VarianteProduit;
import sn.boutique.installation.modele.Prestation;
import sn.boutique.noyau.audit.EntiteAuditee;

/**
 * Pack à prix fixe : des variantes (avec quantités) et des prestations d'installation (docs/decisions/0018). Son stock
 * et son économie ne sont jamais enregistrés : ils se calculent sur la composition au moment de la lecture.
 */
@Entity
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Pack extends EntiteAuditee {

    @Column(nullable = false, unique = true, length = 220)
    private String slug;

    /** Identifiant du pack dans les flux et les événements de suivi ; jamais celui d'une variante. */
    @Column(nullable = false, unique = true, length = 64)
    private String sku;

    @Column(nullable = false, length = 200)
    private String nom;

    @Column(length = 500)
    private String descriptionCourte;

    @Column(columnDefinition = "text")
    private String description;

    @Column(nullable = false)
    private long prix;

    @Column(nullable = false)
    private boolean actif;

    private Instant dateDebut;

    private Instant dateFin;

    /** Durée de la visite d'installation du pack, en créneaux (1 ou 2). */
    @Column(nullable = false)
    private int dureeCreneaux = 1;

    @Column(length = 70)
    private String metaTitre;

    @Column(length = 170)
    private String metaDescription;

    @Version
    @Column(nullable = false)
    private long version;

    @Setter(AccessLevel.NONE)
    @OneToMany(mappedBy = "pack", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("position ASC, id ASC")
    private List<ElementPack> elements = new ArrayList<>();

    @Setter(AccessLevel.NONE)
    @OneToMany(mappedBy = "pack", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("position ASC, id ASC")
    private List<PhotoPack> photos = new ArrayList<>();

    public Pack(String nom, String slug, String sku, long prix) {
        this.nom = nom;
        this.slug = slug;
        this.sku = sku;
        this.prix = prix;
    }

    public ElementPack ajouter(VarianteProduit variante, int quantite) {
        ElementPack element = new ElementPack(this, variante, null, quantite, elements.size());
        elements.add(element);
        return element;
    }

    public ElementPack ajouter(Prestation prestation, int quantite) {
        ElementPack element = new ElementPack(this, null, prestation, quantite, elements.size());
        elements.add(element);
        return element;
    }

    public PhotoPack ajouterPhoto(String url, String idPublic, String texteAlternatif) {
        int position = photos.stream().mapToInt(PhotoPack::getPosition).max().orElse(-1) + 1;
        PhotoPack photo = new PhotoPack(this, url, idPublic, texteAlternatif, position);
        photos.add(photo);
        return photo;
    }

    /** Ordre de la ventilation et des lignes de commande : les produits, puis les prestations. */
    public List<ElementPack> elementsOrdonnes() {
        return Stream.concat(elements.stream().filter(ElementPack::estProduit),
                elements.stream().filter(e -> !e.estProduit())).toList();
    }

    public boolean dansSesDates(Instant instant) {
        return (dateDebut == null || !instant.isBefore(dateDebut)) && (dateFin == null || instant.isBefore(dateFin));
    }

    /** Montré sur le site : actif et dans ses dates. La disponibilité dépend en plus des composants. */
    public boolean visible(Instant instant) {
        return actif && dansSesDates(instant);
    }

    public boolean avecInstallation() {
        return elements.stream().anyMatch(e -> !e.estProduit());
    }
}
