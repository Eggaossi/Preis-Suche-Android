# Preis-Suche-Android - Hinweise fuer Claude

Zuerst lesen: Repo Eggaossi/KI_Allgemein (GitHub-Gesamt-KI_Info.txt, KI_Allgemein.txt), dann
`Preis-Suche-Android-KI_Info.txt`.

## Projekt
- Android-App "Preis-Suche" (Kotlin, ohne Compose, Oberflaeche im Code), Paket de.ossi.preissuche
- Geruest aus Shelly-Uebersicht-Android (BaseActivity, Themes, Frames, Prefs mit Keystore)
- Preisvergleich ueber die Claude API mit Websuche (PriceSearch.kt), Antwort als JSON
- Kosten je Suche werden mitgezaehlt (Guthaben + Protokoll zum Gegenpruefen)
- Gebaut NUR von GitHub Actions (.github/workflows/build.yml) -> Zweig apk (app.apk + version.txt)
- Feste Werte in Config.kt (Modelle, Preise, Lieferlaender); Signatur app/preissuche.jks nie austauschen

## Regeln des Nutzers
- Immer Deutsch, ein Schritt auf einmal, vor groesseren Aenderungen Konzept bestaetigen lassen
- Vor sichtbaren Aenderungen Mockup zeigen
- Erst 6 Aenderungen sammeln, dann bauen (Nutzer 08.12.2026: "Jetzt immer 6 Verbesserungen sonst net baun";
  vorher 3). Gesammelte Punkte stehen in der KI_Info unter "GESAMMELT FUER DEN NAECHSTEN BUILD".
- KI_Info bei jeder Aenderung mitpflegen (Abschnitt Stand, mit Datum)
- Ehrlich sagen, was nur gebaut und NICHT am Handy / mit echter API getestet ist
- Keine Emoji in Knoepfen und Titeln, Rot nur fuer Gefahr/Loeschen
- Dateien nie loeschen, ausser ausdruecklich gewuenscht
- API-Schluessel nie ins Repo, in Doku oder in den Chat
- Fertige Aenderungen gleich nach main uebernehmen
