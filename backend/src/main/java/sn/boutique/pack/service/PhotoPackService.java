package sn.boutique.pack.service;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;
import sn.boutique.catalogue.validation.TexteAlternatifValidateur;
import sn.boutique.media.FichierVerifie;
import sn.boutique.media.IdentifiantsMedias;
import sn.boutique.media.StockageMedia.MediaStocke;
import sn.boutique.media.NettoyageStockage;
import sn.boutique.media.StockageMedia;
import sn.boutique.media.UsageImage;
import sn.boutique.media.VerificationFichiers;
import sn.boutique.noyau.erreur.ParametreInvalideException;
import sn.boutique.noyau.erreur.RegleMetierException;
import sn.boutique.noyau.erreur.RessourceIntrouvableException;
import sn.boutique.pack.depot.PackDepot;
import sn.boutique.pack.dto.PackAdmin;
import sn.boutique.pack.modele.Pack;
import sn.boutique.pack.modele.PhotoPack;

/** Photos propres aux packs : mêmes contrôles et même stockage que les photos de produits. */
@Service
@RequiredArgsConstructor
public class PhotoPackService {

    static final int PHOTOS_MAX = 8;

    private final PackDepot depot;
    private final PackAdminService packs;
    private final VerificationFichiers verification;
    private final StockageMedia stockage;
    private final IdentifiantsMedias identifiants;
    private final NettoyageStockage nettoyage;
    private final TransactionTemplate transaction;

    public PackAdmin.Detail ajouter(long packId, List<MultipartFile> fichiers, List<String> textes) {
        if (fichiers == null || fichiers.isEmpty() || textes.size() != fichiers.size()) {
            throw new ParametreInvalideException("fichiers", "Envoyez un texte alternatif par photo.");
        }
        for (String texte : textes) {
            if (!TexteAlternatifValidateur.estValide(texte)) {
                throw new ParametreInvalideException("textesAlternatifs", "Chaque photo a un texte qui la décrit en "
                        + TexteAlternatifValidateur.LONGUEUR_MIN + " à " + TexteAlternatifValidateur.LONGUEUR_MAX
                        + " caractères.");
            }
        }
        String slug = transaction.execute(statut -> {
            Pack pack = packs.trouver(packId);
            verifierLimite(pack, fichiers.size());
            return pack.getSlug();
        });
        // Tous les fichiers sont vérifiés avant le premier envoi ; l'envoi se fait hors transaction
        List<FichierVerifie> verifies = new ArrayList<>();
        for (MultipartFile fichier : fichiers) {
            verifies.add(verification.verifierImage(contenu(fichier), UsageImage.PRODUIT));
        }
        List<MediaStocke> envoyes = new ArrayList<>();
        try {
            for (FichierVerifie fichier : verifies) {
                envoyes.add(stockage.envoyerImage(fichier, identifiants.nouvelIdPublic(UsageImage.PRODUIT, "pack-" + slug)));
            }
            return transaction.execute(statut -> {
                Pack pack = depot.verrouiller(packId)
                        .orElseThrow(() -> new RessourceIntrouvableException("Pack", packId));
                verifierLimite(pack, envoyes.size());
                for (int i = 0; i < envoyes.size(); i++) {
                    MediaStocke stocke = envoyes.get(i);
                    pack.ajouterPhoto(stockage.urlImage(stocke), stocke.idPublic(), textes.get(i).strip());
                }
                depot.flush();
                packs.publier(packId);
                return packs.detail(pack);
            });
        } catch (RuntimeException e) {
            envoyes.forEach(s -> nettoyage.supprimer(s.idPublic(), StockageMedia.TypeRessource.IMAGE,
                    "compensation : photo du pack " + packId));
            throw e;
        }
    }

    /** La photo passe en tête : c'est elle que montrent les listes, le panier et les flux. */
    public PackAdmin.Detail mettreEnPremier(long packId, long photoId) {
        return transaction.execute(statut -> {
            Pack pack = packs.trouver(packId);
            PhotoPack choisie = photo(pack, photoId);
            int position = 1;
            for (PhotoPack p : pack.getPhotos().stream().sorted(Comparator.comparingInt(PhotoPack::getPosition)).toList()) {
                p.setPosition(p.equals(choisie) ? 0 : position++);
            }
            depot.flush();
            packs.publier(packId);
            return packs.detail(pack);
        });
    }

    public PackAdmin.Detail supprimer(long packId, long photoId) {
        return transaction.execute(statut -> {
            Pack pack = packs.trouver(packId);
            PhotoPack photo = photo(pack, photoId);
            pack.getPhotos().remove(photo);
            packs.retirerFichier(photo, "suppression d'une photo du pack " + pack.getSlug());
            depot.flush();
            packs.publier(packId);
            return packs.detail(pack);
        });
    }

    private static PhotoPack photo(Pack pack, long photoId) {
        return pack.getPhotos().stream().filter(p -> p.getId() == photoId).findFirst()
                .orElseThrow(() -> new RessourceIntrouvableException("Photo", photoId));
    }

    private static void verifierLimite(Pack pack, int nouvelles) {
        if (pack.getPhotos().size() + nouvelles > PHOTOS_MAX) {
            throw new RegleMetierException("TROP_D_IMAGES", "Un pack peut avoir au plus %d photos.".formatted(PHOTOS_MAX));
        }
    }

    private static byte[] contenu(MultipartFile fichier) {
        try {
            return fichier.getBytes();
        } catch (IOException e) {
            throw new ParametreInvalideException("fichiers", "Fichier illisible.");
        }
    }
}
