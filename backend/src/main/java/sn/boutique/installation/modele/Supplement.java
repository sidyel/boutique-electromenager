package sn.boutique.installation.modele;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Version;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import sn.boutique.noyau.audit.EntiteAuditee;

/**
 * Supplément à prix fixe constaté sur place par le technicien (« mètre de liaison supplémentaire », « support sur
 * toiture »), encaissé à l'installation avec trace dans la commande et la facture.
 */
@Entity
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Supplement extends EntiteAuditee {

    @Version
    @Setter(AccessLevel.NONE)
    private Long version;

    @Column(nullable = false, unique = true, length = 40)
    private String code;

    @Column(nullable = false, length = 150)
    private String nom;

    @Column(length = 1000)
    private String description;

    /** Unité de comptage pour la saisie du technicien : « mètre », « support »… */
    @Column(nullable = false, length = 30)
    private String unite = "unité";

    @Column(nullable = false)
    private long prix;

    @Column(nullable = false)
    private boolean actif = true;

    public Supplement(String code, String nom, long prix) {
        this.code = code;
        this.nom = nom;
        this.prix = prix;
    }
}
