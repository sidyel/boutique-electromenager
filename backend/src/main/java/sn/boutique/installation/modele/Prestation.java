package sn.boutique.installation.modele;

import java.util.HashSet;
import java.util.Set;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Version;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import sn.boutique.noyau.audit.EntiteAuditee;

/**
 * Prestation d'installation à prix fixe par type d'appareil (« Installation split mural jusqu'à 1,5 CV »).
 * Le prix et le libellé sont copiés sur la ligne de commande : changer le tarif ne touche jamais une commande passée.
 */
@Entity
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Prestation extends EntiteAuditee {

    /** Verrou optimiste : deux administrateurs ne s'écrasent jamais. */
    @Version
    @Setter(AccessLevel.NONE)
    private Long version;

    /** Code court et stable (SKU de la ligne de commande et de la facture). */
    @Column(nullable = false, unique = true, length = 40)
    private String code;

    @Column(nullable = false, length = 150)
    private String nom;

    /** Adresse de la page d'installation ; attribuée à la création, gardée à vie (l'ancienne redirige après un renommage). */
    @Column(length = 150)
    private String slug;

    @Column(length = 1000)
    private String description;

    /** Ce qui est inclus : « 3 m de liaison frigorifique, support mural, mise en service ». */
    @Column(nullable = false, length = 1000)
    private String inclus = "";

    @Column(nullable = false)
    private long prix;

    /** Durée en créneaux (demi-journées) : 1 ou 2. Au-delà, c'est un devis. */
    @Column(nullable = false)
    private int dureeCreneaux = 1;

    /** Garantie d'installation en mois, distincte de la garantie du fabricant. */
    @Column(nullable = false)
    private int garantieMois = 12;

    @Column(nullable = false)
    private boolean actif = true;

    /** Catégories de produits concernées ; vide = toutes. */
    @ElementCollection
    @CollectionTable(name = "prestation_categorie", joinColumns = @JoinColumn(name = "prestation_id"))
    @Column(name = "categorie_id")
    private Set<Long> categorieIds = new HashSet<>();

    /** Plage de puissance couverte, en CV (V63, facultative) : sert à avertir dans l'administration. */
    @Column(precision = 4, scale = 1)
    private java.math.BigDecimal puissanceCvMin;

    @Column(precision = 4, scale = 1)
    private java.math.BigDecimal puissanceCvMax;

    public Prestation(String code, String nom, long prix) {
        this.code = code;
        this.nom = nom;
        this.prix = prix;
    }

    /** Libellé écrit sur la ligne de commande et la facture, garantie comprise. */
    public String libelleFacture() {
        return garantieMois > 0 ? nom + " (garantie d'installation " + garantieMois + " mois)" : nom;
    }
}
