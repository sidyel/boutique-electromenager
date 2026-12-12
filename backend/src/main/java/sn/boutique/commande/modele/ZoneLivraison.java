package sn.boutique.commande.modele;

import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Version;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import sn.boutique.noyau.audit.EntiteAuditee;

/**
 * Zone de livraison avec son tarif : « Dakar Plateau », « Banlieue », « Thiès »…
 */
@Entity
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ZoneLivraison extends EntiteAuditee {

    /** Verrou optimiste : deux administrateurs ne s'écrasent jamais. */
    @Version
    private Long version;

    @Column(nullable = false, unique = true, length = 80)
    private String nom;

    /** Adresse de la page d'installation de la zone ; attribuée à la création, l'ancienne redirige après un renommage. */
    @Column(length = 150)
    private String slug;

    /** Villes et quartiers couverts : ["Plateau", "Médina", "Fann"]. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false)
    private List<String> villesQuartiers = new ArrayList<>();

    /** Frais de livraison en FCFA. */
    @Column(nullable = false)
    private long tarif;

    @Column(nullable = false)
    private int delaiJours;

    @Column(nullable = false)
    private boolean actif = true;

    /** L'installation par nos techniciens est proposée dans cette zone. */
    @Column(nullable = false)
    private boolean installationDisponible;

    /** Délai minimum entre la commande et l'installation (jours). */
    @Column(nullable = false)
    private int delaiInstallationJours = 2;

    /** Nombre d'installations possibles par demi-journée dans la zone. */
    @Column(nullable = false)
    private int capaciteCreneau = 10;

    /** Supplément de déplacement (FCFA), facturé une fois par visite. */
    @Column(nullable = false)
    private long supplementDeplacement;

    public ZoneLivraison(String nom, long tarif, int delaiJours) {
        this.nom = nom;
        this.tarif = tarif;
        this.delaiJours = delaiJours;
    }
}
