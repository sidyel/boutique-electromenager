package sn.boutique.noyau.csp;

import java.time.Duration;

import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import sn.boutique.noyau.limitation.CleReseau;
import sn.boutique.noyau.limitation.LimiteurDebit;
import sn.boutique.noyau.limitation.ProprietesLimitation.Regle;

/**
 * Réception des rapports de violation de la CSP, envoyés par les navigateurs sans authentification. Réponse toujours 204,
 * sans rien dire de ce qui a été gardé ; au-delà de la limite par adresse (ou de la taille), l'envoi est ignoré.
 */
@RestController
@RequiredArgsConstructor
public class RapportsCspControleur {

    static final int TAILLE_MAXIMALE = 16 * 1024;
    static final Regle LIMITE = new Regle(60, Duration.ofMinutes(10));

    private final RapportsCspService service;
    private final LimiteurDebit limiteur;

    @PostMapping("/api/rapports-csp")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void recevoir(@RequestBody(required = false) byte[] corps, HttpServletRequest requete) {
        if (corps == null || corps.length > TAILLE_MAXIMALE
                || limiteur.compter("rapports-csp-ip", LIMITE, CleReseau.de(requete.getRemoteAddr())).depasse(LIMITE)) {
            return;
        }
        service.enregistrer(corps);
    }
}
