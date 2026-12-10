package sn.boutique.pack.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.Arrays;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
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
import sn.boutique.pack.dto.PackAdmin;
import sn.boutique.pack.service.PackAdminService;
import sn.boutique.pack.service.PhotoPackService;

@RestController
@RequestMapping("/api/admin/packs")
@RequiredArgsConstructor
public class AdminPackControleur {

    private final PackAdminService service;
    private final PhotoPackService photos;

    @GetMapping
    public ResponseEntity<List<PackAdmin.Ligne>> lister() {
        return sansCache(service.lister());
    }

    @GetMapping("/choix")
    public ResponseEntity<List<PackAdmin.Choix>> choix(@RequestParam(required = false) String q) {
        return sansCache(service.choix(q));
    }

    @PostMapping("/apercu")
    public ResponseEntity<PackAdmin.Apercu> apercu(@Valid @RequestBody PackAdmin.ApercuRequete requete) {
        return sansCache(service.apercu(requete));
    }

    @GetMapping("/{id}")
    public ResponseEntity<PackAdmin.Detail> lire(@PathVariable long id) {
        return sansCache(service.lire(id));
    }

    @PostMapping
    public ResponseEntity<PackAdmin.Detail> creer(@Valid @RequestBody PackAdmin.Requete requete) {
        return ResponseEntity.status(201).cacheControl(CacheControl.noStore()).body(service.creer(requete));
    }

    @PutMapping("/{id}")
    public ResponseEntity<PackAdmin.Detail> modifier(@PathVariable long id, @Valid @RequestBody PackAdmin.Requete requete) {
        return sansCache(service.modifier(id, requete));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> supprimer(@PathVariable long id) {
        service.supprimer(id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping(value = "/{id}/photos", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<PackAdmin.Detail> ajouterPhotos(
            @PathVariable long id, @RequestParam(name = "fichiers", required = false) List<MultipartFile> fichiers,
            HttpServletRequest requete) {
        String[] textes = requete.getParameterValues("textesAlternatifs");
        return ResponseEntity.status(201).cacheControl(CacheControl.noStore())
                .body(photos.ajouter(id, fichiers, textes == null ? List.of() : Arrays.asList(textes)));
    }

    @PutMapping("/{id}/photos/{photoId}/principale")
    public ResponseEntity<PackAdmin.Detail> photoPrincipale(@PathVariable long id, @PathVariable long photoId) {
        return sansCache(photos.mettreEnPremier(id, photoId));
    }

    @DeleteMapping("/{id}/photos/{photoId}")
    public ResponseEntity<PackAdmin.Detail> supprimerPhoto(@PathVariable long id, @PathVariable long photoId) {
        return sansCache(photos.supprimer(id, photoId));
    }

    private static <T> ResponseEntity<T> sansCache(T corps) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(corps);
    }
}
