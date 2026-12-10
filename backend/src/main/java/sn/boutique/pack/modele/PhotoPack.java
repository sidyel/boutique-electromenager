package sn.boutique.pack.modele;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import sn.boutique.noyau.audit.EntiteAuditee;

/** Photo propre au pack ; sans photo, le pack montre celles de ses produits. */
@Entity
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PhotoPack extends EntiteAuditee {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "pack_id", nullable = false)
    private Pack pack;

    @Column(nullable = false, length = 500)
    private String url;

    @Column(length = 255)
    private String idPublic;

    @Column(nullable = false, length = 200)
    private String texteAlternatif;

    @Setter
    @Column(nullable = false)
    private int position;

    PhotoPack(Pack pack, String url, String idPublic, String texteAlternatif, int position) {
        this.pack = pack;
        this.url = url;
        this.idPublic = idPublic;
        this.texteAlternatif = texteAlternatif;
        this.position = position;
    }
}
