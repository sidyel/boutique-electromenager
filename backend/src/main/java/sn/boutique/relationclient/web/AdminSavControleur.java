package sn.boutique.relationclient.web;

import java.util.Map;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import sn.boutique.administration.journal.JournalAdministration;
import sn.boutique.catalogue.dto.PageReponse;
import sn.boutique.relationclient.dto.RelationClient.CommandeSav;
import sn.boutique.relationclient.dto.RelationClient.CreationSavRequete;
import sn.boutique.relationclient.dto.RelationClient.MessageSavRequete;
import sn.boutique.relationclient.dto.RelationClient.PhotoSav;
import sn.boutique.relationclient.dto.RelationClient.SavDetail;
import sn.boutique.relationclient.dto.RelationClient.SavLigne;
import sn.boutique.relationclient.dto.RelationClient.StatutSavRequete;
import sn.boutique.relationclient.service.SavAdminService;
import sn.boutique.relationclient.service.SavAdminService.Resultat;

/** Après-vente : SERVICE_CLIENT, ADMIN et SUPER_ADMIN (règles dans SecuriteConfig). Journal des changements. */
@RestController
@RequestMapping("/api/admin/sav")
@RequiredArgsConstructor
public class AdminSavControleur {

    private static final int TAILLE_MAX = 100;

    private final SavAdminService sav;
    private final sn.boutique.installation.service.SavInterventionService interventions;
    private final JournalAdministration journal;

    /** {@code statut} : ACTIVES (par défaut), TOUS ou un statut précis. */
    @GetMapping
    public ResponseEntity<PageReponse<SavLigne>> lister(@RequestParam(defaultValue = "ACTIVES") String statut,
                                                        @RequestParam(required = false) String q,
                                                        @RequestParam(required = false) String objet,
                                                        @RequestParam(required = false) Boolean payante,
                                                        @RequestParam(required = false) String garantie,
                                                        @RequestParam(defaultValue = "1") int page,
                                                        @RequestParam(defaultValue = "20") int taille) {
        return sansCache(sav.lister(statut, q, objet, payante, garantie, Math.max(page, 1), Math.clamp(taille, 1, TAILLE_MAX)));
    }

    /** Commandes à proposer pour saisir une demande : recherche par numéro (CMD-…), téléphone ou nom. */
    @GetMapping("/commandes")
    public ResponseEntity<java.util.List<CommandeSav>> chercherCommandes(@RequestParam String q) {
        return sansCache(sav.chercherCommandes(q));
    }

    @GetMapping("/{id}")
    public ResponseEntity<SavDetail> lire(@PathVariable Long id) {
        return sansCache(sav.lire(id));
    }

    /** Demande saisie au nom d'un client, rattachée à sa commande (et éventuellement à une ligne). */
    @Transactional
    @PostMapping
    public ResponseEntity<SavDetail> creer(@Valid @RequestBody CreationSavRequete requete) {
        SavDetail detail = sav.creer(requete.commandeId(), requete.ligneCommandeId(), requete.motif(), requete.description());
        journal.enregistrer("SAV_CREE_PAR_EQUIPE", "DemandeSav", detail.id(), null,
                Map.of("commande", detail.commandeNumero(), "motif", detail.motif().name()));
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore()).body(detail);
    }

    @Transactional
    @PostMapping("/{id}/messages")
    public ResponseEntity<SavDetail> ajouterMessage(@PathVariable Long id, @Valid @RequestBody MessageSavRequete requete) {
        return journaliser("SAV_MESSAGE", id, sav.ajouterMessage(id, requete.version(), requete.contenu(), requete.noteInterne()));
    }

    @Transactional
    @PutMapping("/{id}/statut")
    public ResponseEntity<SavDetail> changerStatut(@PathVariable Long id, @Valid @RequestBody StatutSavRequete requete) {
        return journaliser("SAV_STATUT", id, sav.changerStatut(id, requete.version(), requete.statut(), requete.motif()));
    }

    /** Fixe l'intervention (date, créneau, technicien) : la demande devient « planifiée » et le client en est prévenu. */
    @Transactional
    @PostMapping("/{id}/intervention")
    public ResponseEntity<SavDetail> planifier(@PathVariable Long id, @Valid @RequestBody sn.boutique.relationclient.dto.RelationClient.InterventionSavRequete requete) {
        interventions.planifier(id, requete.date(), requete.creneau(), requete.technicienId());
        return sansCache(sav.lire(id));
    }

    @Transactional
    @DeleteMapping("/{id}/intervention")
    public ResponseEntity<SavDetail> annulerIntervention(@PathVariable Long id) {
        interventions.annuler(id);
        return sansCache(sav.lire(id));
    }

    /** Multipart : {@code fichier}. */
    @Transactional
    @PostMapping(path = "/{id}/photos", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<PhotoSav> ajouterPhoto(@PathVariable Long id, @RequestParam(required = false) MultipartFile fichier) {
        PhotoSav photo = sav.ajouterPhoto(id, fichier);
        journal.enregistrer("SAV_PHOTO_AJOUTEE", "DemandeSav", id, null, Map.of("photos", photo.total()));
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore()).body(photo);
    }

    /** Retire une photo (le fichier est aussi supprimé du stockage) ; journalisé. */
    @Transactional
    @DeleteMapping("/{id}/photos")
    public ResponseEntity<PhotoSav> retirerPhoto(@PathVariable Long id, @RequestParam String url) {
        PhotoSav restant = sav.retirerPhoto(id, url);
        journal.enregistrer("SAV_PHOTO_RETIREE", "DemandeSav", id, Map.of("photo", url), Map.of("photos", restant.total()));
        return sansCache(restant);
    }

    private ResponseEntity<SavDetail> journaliser(String action, Long id, Resultat resultat) {
        journal.enregistrer(action, "DemandeSav", id, resultat.avant(), resultat.apres());
        return sansCache(resultat.detail());
    }

    private static <T> ResponseEntity<T> sansCache(T corps) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(corps);
    }
}
