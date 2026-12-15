# Biedronka v2 (plugin Paper 26.2)

Rangi: OP (czerwona), Technik (turkusowa), Gracz Sigma (fioletowa), Gracz (szara), Hacker (zielona).
Komendy: /sklep /praca /kasa /przelew /hack /adminpanel (tylko OP) /ranga /tag /nick /struktura
/heal /feed /fly /god /vanish /invsee /mute /unmute /bc /speed /clearinv /dajkase
Technik i OP maja prawdziwego opa serwera (wszystkie komendy vanilli), ale /adminpanel tylko OP.

## Jak zrobic plik .jar
Opcja A (GitHub, bez instalowania niczego):
 1. Utworz repo na GitHubie, wgraj cala zawartosc tego folderu (razem z .github).
 2. Zakladka Actions -> build -> pobierz artefakt BiedronkaV2.jar.
Opcja B (u siebie): zainstaluj JDK 25 i Maven, wpisz `mvn package`, jar bedzie w target/.

## Instalacja
Wrzuc BiedronkaV2.jar do folderu plugins/ serwera Paper 26.2 (Java 25) i uruchom.
Gracze nie potrzebuja zadnych modow. Pierwszy gracz z opem dostaje range OP.
