"""Contrôle un flux produits contre les règles des spécifications officielles (ADR 0011).

Usage : python -I infra/scripts/valider_flux.py google|meta fichier.xml
Code de sortie 0 si tout passe. Bibliothèque standard seulement.
"""
import re
import sys
import xml.etree.ElementTree as ET

G = "{http://base.google.com/ns/1.0}"
REGLES = {
    "google": {"id": 50, "title": 150, "description": 5000, "disponibilites": {"in_stock", "out_of_stock", "preorder", "backorder"}},
    "meta": {"id": 100, "title": 200, "description": 9999, "disponibilites": {"in stock", "out of stock"}},
}
PRIX = re.compile(r"^\d+(\.\d{1,2})? [A-Z]{3}$")


def cle_gtin(g):
    somme = sum(int(c) * (3 if i % 2 == 0 else 1) for i, c in enumerate(reversed(g[:-1])))
    return (10 - somme % 10) % 10 == int(g[-1])


def valider(plateforme, chemin):
    r = REGLES[plateforme]
    erreurs = []
    racine = ET.parse(chemin).getroot()
    if racine.tag != "rss" or racine.get("version") != "2.0":
        erreurs.append("racine attendue : <rss version=\"2.0\">")
    articles = racine.findall("channel/item")
    vus = set()
    for a in articles:
        def valeurs(nom):
            return [(e.text or "") for e in a.findall(nom if nom in ("title", "description", "link") else G + nom)]

        ident = (valeurs("id") or ["?"])[0]

        def erreur(message):
            erreurs.append(f"{ident} : {message}")

        for nom in ("id", "title", "description", "link", "image_link", "availability", "price", "condition", "brand"):
            if len(valeurs(nom)) != 1 or not valeurs(nom)[0].strip():
                erreur(f"« {nom} » obligatoire, une seule fois")
        if erreurs and any(m.startswith(ident) for m in erreurs):
            continue
        if ident in vus:
            erreur("identifiant en double")
        vus.add(ident)
        for nom, maxi in (("id", r["id"]), ("title", r["title"]), ("description", r["description"]),
                          ("brand", 70), ("mpn", 70), ("item_group_id", 50), ("product_type", 750),
                          ("link", 2000), ("image_link", 2000)):
            for v in valeurs(nom):
                if len(v) > maxi:
                    erreur(f"« {nom} » dépasse {maxi} caractères")
        description = valeurs("description")[0]
        if re.search(r"</?[a-zA-Z][^>]*>", description) or re.search(r"https?://", description):
            erreur("description : ni HTML ni lien")
        for nom in ("link", "image_link", "additional_image_link"):
            for v in valeurs(nom):
                if not v.startswith("https://") and not v.startswith("http://") or not v.isascii() or " " in v:
                    erreur(f"« {nom} » : adresse absolue en ASCII attendue ({v})")
        for v in valeurs("image_link") + valeurs("additional_image_link"):
            taille = re.search(r"/c_pad,b_white,w_(\d+),h_(\d+),f_jpg,q_auto/", v)
            if not taille or taille[1] != taille[2] or int(taille[1]) < 800:
                erreur("image : transformation carrée d'au moins 800 px attendue")
        if len(valeurs("additional_image_link")) > 10:
            erreur("plus de 10 images supplémentaires")
        if valeurs("availability")[0] not in r["disponibilites"]:
            erreur(f"disponibilité inconnue : {valeurs('availability')[0]}")
        if valeurs("condition")[0] not in ("new", "refurbished", "used"):
            erreur("condition inconnue")
        prix = valeurs("price")[0]
        if not PRIX.match(prix):
            erreur(f"format de prix : {prix}")
        for promo in valeurs("sale_price"):
            if not PRIX.match(promo) or promo.split()[1] != prix.split()[1] or float(promo.split()[0]) >= float(prix.split()[0]):
                erreur(f"sale_price doit être inférieur à price, même devise : {promo} / {prix}")
        for g in valeurs("gtin"):
            if not re.fullmatch(r"\d{8}|\d{12,14}", g) or not cle_gtin(g):
                erreur(f"GTIN invalide : {g}")
        sans = not valeurs("gtin") and not valeurs("mpn")
        if sans != (valeurs("identifier_exists") == ["no"]):
            erreur("identifier_exists=no exactement quand il n'y a ni gtin ni mpn")
        if a.find(G + "shipping") is not None:
            erreur("la livraison ne figure pas dans les flux")
    return len(articles), erreurs


if __name__ == "__main__":
    nombre, erreurs = valider(sys.argv[1], sys.argv[2])
    for e in erreurs[:50]:
        print("ERREUR", e)
    print(f"{sys.argv[1]} : {nombre} article(s), {len(erreurs)} erreur(s)")
    sys.exit(1 if erreurs or nombre == 0 else 0)
