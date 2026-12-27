package sn.boutique.catalogue.service;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;
import sn.boutique.catalogue.depot.MediaProduitDepot;
import sn.boutique.catalogue.depot.ProduitDepot;
import sn.boutique.catalogue.dto.MediasProduitAdminReponse;
import sn.boutique.catalogue.dto.ModificationMediaRequete;
import sn.boutique.catalogue.evenement.DonneesPubliquesModifiees;
import sn.boutique.catalogue.modele.MediaProduit;
import sn.boutique.catalogue.modele.Produit;
import sn.boutique.catalogue.modele.TypeMedia;
import sn.boutique.catalogue.modele.VarianteProduit;
import sn.boutique.catalogue.validation.TexteAlternatifValidateur;
import sn.boutique.media.FichierVerifie;
import sn.boutique.media.IdentifiantsMedias;
import sn.boutique.media.MediaRetire;
import sn.boutique.media.NettoyageStockage;
import sn.boutique.media.ProprietesMedias;
import sn.boutique.media.StockageMedia;
import sn.boutique.media.StockageMedia.MediaStocke;
import sn.boutique.media.StockageMedia.TypeRessource;
import sn.boutique.media.UsageImage;
import sn.boutique.media.VerificationFichiers;
import sn.boutique.noyau.erreur.ConflitException;
import sn.boutique.noyau.erreur.ParametreInvalideException;
import sn.boutique.noyau.erreur.RegleMetierException;
import sn.boutique.noyau.erreur.RessourceIntrouvableException;

/**
 * Images des produits dans le back-office (ADR 0005).
 * <p>
 * Envoi : contrôles, vérification des fichiers, envoi à Cloudinary <strong>hors transaction</strong>, puis
 * enregistrement sous verrou du produit ; si l'enregistrement échoue, les fichiers envoyés sont supprimés
 * (compensation). Suppression : en base d'abord, puis sur Cloudinary après la validation.
 * Les médias sans idPublic (images de démonstration servies par le site) ne déclenchent aucun appel.
 */
@Service
@RequiredArgsConstructor
public class MediaAdminService {

    /** Même fichier déjà présent sur le produit, ou deux fois dans le même envoi (409). */
    public static final String IMAGE_DEJA_PRESENTE = "IMAGE_DEJA_PRESENTE";
    static final String INDEX_EMPREINTE = "ux_media_produit_empreinte";

    private final ProduitDepot produitDepot;
    private final MediaProduitDepot mediaDepot;
    private final VerificationFichiers verification;
    private final IdentifiantsMedias identifiants;
    private final StockageMedia stockage;
    private final NettoyageStockage nettoyage;
    private final ProprietesMedias proprietes;
    private final TransactionTemplate transaction;
    private final ApplicationEventPublisher evenements;

    @Transactional(readOnly = true)
    public MediasProduitAdminReponse lister(Long produitId) {
        return reponse(trouverProduit(produitId));
    }

    /**
     * @param textesAlternatifs un par fichier, dans le même ordre
     * @param varianteId        variante commune aux images envoyées (facultative)
     */
    public MediasProduitAdminReponse ajouterImages(Long produitId, List<MultipartFile> fichiers,
                                                   List<String> textesAlternatifs, Long varianteId) {
        List<String> textes = verifierTextes(fichiers, textesAlternatifs);
        List<byte[]> contenus = new ArrayList<>();
        for (int i = 0; i < fichiers.size(); i++) {
            contenus.add(contenu(fichiers.get(i), i));
        }
        List<String> empreintes = empreintes(contenus);

        // 1. Contrôles rapides avant tout travail coûteux, dont les doublons : rien n'est envoyé au stockage pour rien
        String slug = transaction.execute(statut -> {
            Produit produit = trouverProduit(produitId);
            varianteDuProduit(produit, varianteId);
            verifierLimite(produit, fichiers.size());
            verifierDoublons(produit, empreintes);
            return produit.getSlug();
        });

        // 2. Tous les fichiers sont vérifiés avant le premier envoi : un fichier refusé, rien n'est envoyé
        List<FichierVerifie> verifies = new ArrayList<>();
        for (int i = 0; i < fichiers.size(); i++) {
            try {
                verifies.add(verification.verifierImage(contenus.get(i), UsageImage.PRODUIT));
            } catch (RegleMetierException e) {
                throw new RegleMetierException(e.getCode(), "Fichier n° " + (i + 1) + " : " + e.getMessage());
            }
        }

        List<String> avertissements = new ArrayList<>();
        for (int i = 0; i < verifies.size(); i++) {
            String avertissement = VerificationFichiers.avertissement(verifies.get(i), UsageImage.PRODUIT);
            if (avertissement != null) {
                avertissements.add("Fichier n° " + (i + 1) + nomFichier(fichiers.get(i)) + " : " + avertissement);
            }
        }

        // 3. Envoi, hors transaction
        List<MediaStocke> envoyes = new ArrayList<>();
        try {
            for (FichierVerifie fichier : verifies) {
                envoyes.add(stockage.envoyerImage(fichier, identifiants.nouvelIdPublic(UsageImage.PRODUIT, slug)));
            }
        } catch (RuntimeException e) {
            compenser(envoyes, "envoi interrompu, produit " + produitId);
            throw e;
        }

        // 4. Enregistrement ; en cas d'échec, les fichiers envoyés ne doivent pas rester orphelins
        try {
            return transaction.execute(statut -> enregistrer(produitId, envoyes, textes, empreintes, varianteId))
                    .avecAvertissements(avertissements);
        } catch (DataIntegrityViolationException e) {
            compenser(envoyes, "enregistrement impossible, produit " + produitId);
            if (String.valueOf(e.getMessage()).contains(INDEX_EMPREINTE)) {
                // Envoi simultané du même fichier : l'index unique a tranché, l'autre envoi a gagné
                throw new ConflitException(IMAGE_DEJA_PRESENTE, "Ce fichier vient d'être ajouté à ce produit par un "
                        + "autre envoi.");
            }
            throw e;
        } catch (RuntimeException e) {
            compenser(envoyes, "enregistrement impossible, produit " + produitId);
            throw e;
        }
    }

    private MediasProduitAdminReponse enregistrer(Long produitId, List<MediaStocke> envoyes, List<String> textes,
                                                  List<String> empreintes, Long varianteId) {
        // Verrou : deux envois simultanés ne dépassent pas la limite à eux deux
        Produit produit = produitDepot.verrouiller(produitId)
                .orElseThrow(() -> new RessourceIntrouvableException("Produit", String.valueOf(produitId)));
        VarianteProduit variante = varianteDuProduit(produit, varianteId);
        verifierLimite(produit, envoyes.size());
        // Sous verrou : un envoi du même fichier validé entre-temps est vu ici
        verifierDoublons(produit, empreintes);
        boolean sansPrincipale = produit.getMedias().stream().noneMatch(MediaProduit::isPrincipal);
        for (int i = 0; i < envoyes.size(); i++) {
            MediaStocke stocke = envoyes.get(i);
            MediaProduit media = produit.ajouterMedia(TypeMedia.IMAGE, stockage.urlImage(stocke), textes.get(i));
            media.setIdPublic(stocke.idPublic());
            media.setEmpreinte(empreintes.get(i));
            media.setVariante(variante);
            media.setPrincipal(sansPrincipale && i == 0);
        }
        produitDepot.flush();
        publierModification(produit);
        return reponse(produit);
    }

    /** Ordre d'affichage : la liste doit citer chacun des médias du produit, une seule fois. */
    @Transactional
    public MediasProduitAdminReponse ordonner(Long produitId, List<Long> ids) {
        Produit produit = trouverProduit(produitId);
        Map<Long, MediaProduit> parId = produit.getMedias().stream()
                .collect(Collectors.toMap(MediaProduit::getId, Function.identity()));
        if (ids.size() != parId.size() || !new HashSet<>(ids).equals(parId.keySet())) {
            throw new RegleMetierException("ORDRE_INCOMPLET",
                    "L'ordre doit citer chacun des %d médias du produit une seule fois.".formatted(parId.size()));
        }
        for (int position = 0; position < ids.size(); position++) {
            parId.get(ids.get(position)).setPosition(position);
        }
        produit.getMedias().sort(Comparator.comparingInt(MediaProduit::getPosition));
        publierModification(produit);
        return reponse(produit);
    }

    @Transactional
    public MediasProduitAdminReponse definirPrincipal(Long produitId, Long mediaId) {
        Produit produit = trouverProduit(produitId);
        MediaProduit media = mediaDuProduit(produit, mediaId);
        if (media.getType() != TypeMedia.IMAGE) {
            throw new RegleMetierException("PRINCIPAL_IMAGE_SEULEMENT",
                    "Seule une image peut être l'image principale du produit.");
        }
        if (!media.isPrincipal()) {
            // Index unique partiel « une seule principale » : retirer l'ancienne avant de poser la nouvelle
            produit.getMedias().stream().filter(MediaProduit::isPrincipal)
                    .forEach(ancienne -> ancienne.setPrincipal(false));
            mediaDepot.flush();
            media.setPrincipal(true);
            publierModification(produit);
        }
        return reponse(produit);
    }

    @Transactional
    public MediasProduitAdminReponse modifier(Long produitId, Long mediaId, ModificationMediaRequete requete) {
        Produit produit = trouverProduit(produitId);
        MediaProduit media = mediaDuProduit(produit, mediaId);
        if (requete.isTexteAlternatifFourni()) {
            media.setTexteAlternatif(requete.getTexteAlternatif().strip());
        }
        if (requete.isVarianteIdFourni()) {
            media.setVariante(varianteDuProduit(produit, requete.getVarianteId()));
        }
        publierModification(produit);
        return reponse(produit);
    }

    /**
     * Retire le média en base ; son fichier est supprimé du stockage après la validation (plusieurs essais,
     * puis {@code media_orphelin}). La dernière image d'un produit publié ne peut pas être retirée.
     */
    @Transactional
    public MediasProduitAdminReponse supprimer(Long produitId, Long mediaId) {
        Produit produit = trouverProduit(produitId);
        MediaProduit media = mediaDuProduit(produit, mediaId);
        if (media.getType() == TypeMedia.IMAGE && produit.isActif() && nombreImages(produit) == 1) {
            throw new ConflitException("DERNIERE_IMAGE",
                    "C'est la dernière image d'un produit publié : ajouter une autre image ou désactiver d'abord "
                            + "le produit.");
        }
        boolean etaitPrincipale = media.isPrincipal();
        produit.getMedias().remove(media);
        // La suppression part avant la nouvelle image principale (index unique partiel)
        mediaDepot.flush();
        for (int position = 0; position < produit.getMedias().size(); position++) {
            produit.getMedias().get(position).setPosition(position);
        }
        if (etaitPrincipale) {
            produit.getMedias().stream().filter(autre -> autre.getType() == TypeMedia.IMAGE).findFirst()
                    .ifPresent(suivante -> suivante.setPrincipal(true));
        }
        if (media.getIdPublic() != null) {
            evenements.publishEvent(new MediaRetire(media.getIdPublic(), typeRessource(media),
                    "suppression du média " + mediaId + " du produit " + produit.getSlug()));
        }
        publierModification(produit);
        return reponse(produit);
    }

    // ------------------------------------------------------------------------------------------------

    private static List<String> verifierTextes(List<MultipartFile> fichiers, List<String> textesAlternatifs) {
        if (fichiers == null || fichiers.isEmpty()) {
            throw new ParametreInvalideException("fichiers", "Aucun fichier envoyé.");
        }
        List<String> textes = textesAlternatifs == null ? List.of() : textesAlternatifs;
        if (textes.size() != fichiers.size()) {
            throw new ParametreInvalideException("textesAlternatifs", "Un texte alternatif par fichier : "
                    + fichiers.size() + " fichier(s), " + textes.size() + " texte(s).");
        }
        List<String> nettoyes = new ArrayList<>();
        for (int i = 0; i < textes.size(); i++) {
            String texte = textes.get(i);
            if (!TexteAlternatifValidateur.estValide(texte)) {
                throw new ParametreInvalideException("textesAlternatifs[" + i + "]", "Texte alternatif du fichier n° "
                        + (i + 1) + " : il doit décrire l'image en " + TexteAlternatifValidateur.LONGUEUR_MIN + " à "
                        + TexteAlternatifValidateur.LONGUEUR_MAX + " caractères, pas reprendre un nom de fichier.");
            }
            nettoyes.add(texte.strip());
        }
        return nettoyes;
    }

    /** SHA-256 de chaque fichier ; deux fichiers identiques dans le même envoi sont refusés. */
    static List<String> empreintes(List<byte[]> contenus) {
        List<String> empreintes = new ArrayList<>();
        for (int i = 0; i < contenus.size(); i++) {
            String empreinte = sha256(contenus.get(i));
            int premier = empreintes.indexOf(empreinte);
            if (premier >= 0) {
                throw new ConflitException(IMAGE_DEJA_PRESENTE, "Fichiers n° %d et n° %d identiques : envoyez-le une seule fois."
                        .formatted(premier + 1, i + 1));
            }
            empreintes.add(empreinte);
        }
        return empreintes;
    }

    private static void verifierDoublons(Produit produit, List<String> empreintes) {
        for (int i = 0; i < empreintes.size(); i++) {
            String empreinte = empreintes.get(i);
            int numero = i + 1;
            produit.getMedias().stream().filter(media -> empreinte.equals(media.getEmpreinte())).findFirst()
                    .ifPresent(media -> {
                        throw new ConflitException(IMAGE_DEJA_PRESENTE,
                                "Fichier n° %d : déjà présent sur ce produit (média %d, position %d)."
                                        .formatted(numero, media.getId(), media.getPosition() + 1));
                    });
        }
    }

    private static String sha256(byte[] contenu) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(contenu));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 indisponible", e);
        }
    }

    private void verifierLimite(Produit produit, int nouvelles) {
        int max = proprietes.images().maxParProduit();
        long actuelles = nombreImages(produit);
        if (actuelles + nouvelles > max) {
            throw new RegleMetierException("TROP_D_IMAGES",
                    "Un produit peut avoir au plus %d images : %d déjà enregistrée(s), %d envoyée(s)."
                            .formatted(max, actuelles, nouvelles));
        }
    }

    private static long nombreImages(Produit produit) {
        return produit.getMedias().stream().filter(media -> media.getType() == TypeMedia.IMAGE).count();
    }

    private static byte[] contenu(MultipartFile fichier, int index) {
        try {
            return fichier.getBytes();
        } catch (IOException e) {
            throw new ParametreInvalideException("fichiers", "Fichier n° " + (index + 1) + " illisible.");
        }
    }

    /** « (nom.jpg) » pour situer un avertissement, rien si le nom est absent. */
    private static String nomFichier(MultipartFile fichier) {
        String nom = fichier.getOriginalFilename();
        return nom == null || nom.isBlank() ? "" : " (" + nom.strip() + ")";
    }

    void compenser(List<MediaStocke> envoyes, String raison) {
        for (MediaStocke stocke : envoyes) {
            nettoyage.supprimer(stocke.idPublic(), TypeRessource.IMAGE, "compensation : " + raison);
        }
    }

    private Produit trouverProduit(Long produitId) {
        return produitDepot.findById(produitId)
                .orElseThrow(() -> new RessourceIntrouvableException("Produit", String.valueOf(produitId)));
    }

    private static MediaProduit mediaDuProduit(Produit produit, Long mediaId) {
        return produit.getMedias().stream().filter(media -> media.getId().equals(mediaId)).findFirst()
                .orElseThrow(() -> new RessourceIntrouvableException("Média", String.valueOf(mediaId)));
    }

    static VarianteProduit varianteDuProduit(Produit produit, Long varianteId) {
        if (varianteId == null) {
            return null;
        }
        return produit.getVariantes().stream().filter(variante -> variante.getId().equals(varianteId)).findFirst()
                .orElseThrow(() -> new RegleMetierException("VARIANTE_AUTRE_PRODUIT",
                        "La variante " + varianteId + " n'appartient pas à ce produit."));
    }

    /** Vidéo envoyée : ressource vidéo ; image ou miniature d'une vidéo YouTube : ressource image. */
    private static TypeRessource typeRessource(MediaProduit media) {
        return media.getType() == TypeMedia.VIDEO_FICHIER ? TypeRessource.VIDEO : TypeRessource.IMAGE;
    }

    private void publierModification(Produit produit) {
        evenements.publishEvent(new DonneesPubliquesModifiees("médias du produit " + produit.getSlug()));
    }

    private MediasProduitAdminReponse reponse(Produit produit) {
        return MediasProduitAdminReponse.depuis(produit, proprietes);
    }
}
