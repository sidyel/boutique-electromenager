package sn.boutique.pack.web;

import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import sn.boutique.pack.dto.PackPublic;
import sn.boutique.pack.service.PackService;

@RestController
@RequestMapping("/api/packs")
@RequiredArgsConstructor
public class PackControleur {

    private static final int RECHERCHE_MAX = 100;

    private final PackService service;

    @GetMapping
    public List<PackPublic.Resume> lister(@RequestParam(required = false) String categorie,
                                          @RequestParam(required = false) String q) {
        return service.lister(categorie, q == null || q.length() <= RECHERCHE_MAX ? q : q.substring(0, RECHERCHE_MAX));
    }

    @GetMapping("/{slug}")
    public PackPublic.Fiche fiche(@PathVariable String slug) {
        return service.trouverParSlug(slug);
    }
}
