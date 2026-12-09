package sn.boutique.catalogue.modele;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Version;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import sn.boutique.noyau.audit.EntiteAuditee;

/**
 * Marque (fabricant) : LG, Samsung, Midea…
 */
@Entity
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Marque extends EntiteAuditee {

    @Column(nullable = false, length = 80)
    private String nom;

    @Column(nullable = false, unique = true, length = 100)
    private String slug;

    private String logoUrl;

    @Column(columnDefinition = "text")
    private String description;

    @Column(length = 70)
    private String metaTitre;

    @Column(length = 170)
    private String metaDescription;

    /** Verrou optimiste (V29) : le formulaire du back-office renvoie la version lue, un écart donne un 409. */
    @Version
    @Setter(AccessLevel.NONE)
    @Column(nullable = false)
    private long version;

    @Column(length = 200)
    private String logoIdPublic;

    public Marque(String nom, String slug) {
        this.nom = nom;
        this.slug = slug;
    }
}
