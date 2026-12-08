#!/usr/bin/env python3
"""Outils de la répétition de la surveillance (ADR 0014).

  recepteur <port> <fichier>   faux Healthchecks.io : note « chemin | corps » de chaque signal reçu
  messages <adresse mailpit>   nombre de messages reçus
  nouveaux <adresse> <n>       sujet et texte des messages arrivés après les n premiers
  systemctl <fichier> …        faux systemctl : le fichier liste les unités en panne
"""
import http.server
import json
import sys
import urllib.request


def lire_json(url):
    with urllib.request.urlopen(url, timeout=15) as reponse:
        return json.load(reponse)


def recepteur(port, fichier):
    class Recepteur(http.server.BaseHTTPRequestHandler):
        def do_POST(self):
            corps = self.rfile.read(int(self.headers.get("Content-Length") or 0)).decode("utf-8", "replace")
            with open(fichier, "a", encoding="utf-8") as sortie:
                sortie.write(f"{self.path} | {corps}".replace("\n", " ; ") + "\n")
            self.send_response(200)
            self.end_headers()

        def log_message(self, *_):
            pass

    http.server.HTTPServer(("127.0.0.1", int(port)), Recepteur).serve_forever()


def main(action, *arguments):
    sys.stdout.reconfigure(encoding="utf-8")
    if action == "recepteur":
        recepteur(*arguments)
    elif action == "messages":
        print(lire_json(arguments[0] + "/api/v1/messages?limit=1")["total"])
    elif action == "nouveaux":
        adresse, avant = arguments[0], int(arguments[1])
        liste = lire_json(adresse + "/api/v1/messages?limit=200")
        for message in liste["messages"][: max(0, liste["total"] - avant)]:
            print("SUJET :", message["Subject"])
            print(lire_json(f"{adresse}/api/v1/message/{message['ID']}")["Text"])
    elif action == "systemctl":
        fichier, verbe, unite = arguments[0], arguments[1], arguments[-1]
        with open(fichier, encoding="utf-8") as contenu:
            en_panne = unite in contenu.read().split()
        # is-active : 0 si tout va bien ; is-failed : 0 si l'unité est en échec
        sys.exit((1 if en_panne else 0) if verbe == "is-active" else (0 if en_panne else 1))


if __name__ == "__main__":
    main(*sys.argv[1:])
