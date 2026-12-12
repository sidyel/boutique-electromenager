package sn.boutique.relationclient.web;

import java.util.List;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import sn.boutique.noyau.alerte.MessagesAAppeler;

/** Messages importants qui n'ont pas pu partir par e-mail : la liste des clients à appeler (relation client). */
@RestController
@RequestMapping("/api/admin/messages-a-appeler")
@RequiredArgsConstructor
public class AdminMessagesAAppelerControleur {

    private final MessagesAAppeler messages;

    @GetMapping
    public List<MessagesAAppeler.Ligne> lister(@RequestParam(name = "traites", defaultValue = "false") boolean traites) {
        return messages.lister(traites);
    }

    @PostMapping("/{id}/traite")
    public ResponseEntity<Void> marquerTraite(@PathVariable("id") long id) {
        return messages.marquerTraite(id) ? ResponseEntity.noContent().build() : ResponseEntity.notFound().build();
    }
}
