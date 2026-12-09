package sn.boutique.commande.service;

import java.util.regex.Pattern;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.authentification.securite.GenerateurJetons;
import sn.boutique.commande.depot.CommandeDepot;
import sn.boutique.noyau.erreur.RessourceIntrouvableException;

/** Désigne une commande pour son client : par son lien de suivi, ou par son numéro depuis son compte. 404 sinon. */
@Service
@RequiredArgsConstructor
public class AccesCommandeClient {

    private static final Pattern FORMAT_JETON = Pattern.compile("[A-Za-z0-9_-]{43}");

    private final CommandeDepot commandeDepot;

    @Transactional(readOnly = true)
    public long parSuivi(String jeton) {
        if (jeton == null || !FORMAT_JETON.matcher(jeton).matches()) {
            throw new RessourceIntrouvableException("Commande", "suivi");
        }
        return commandeDepot.findByEmpreinteJetonSuivi(GenerateurJetons.empreinte(jeton))
                .orElseThrow(() -> new RessourceIntrouvableException("Commande", "suivi")).getId();
    }

    @Transactional(readOnly = true)
    public long parCompte(String numero, long utilisateurId) {
        return commandeDepot.findByNumero(numero)
                .filter(c -> c.getUtilisateur() != null && c.getUtilisateur().getId() == utilisateurId)
                .orElseThrow(() -> new RessourceIntrouvableException("Commande", numero)).getId();
    }
}
