# přehraj-to pro Android TV a Google TV

Neoficiální aplikace, která ovládá web [Přehraj.to](https://prehrajto.cz) dálkovým ovladačem nebo prstem na telefonu.
S provozovatelem webu nijak nesouvisí. Reklamy, předplatné ani limity webu neobchází a přihlašovací údaje nečte ani neukládá.

## Instalace

Stáhněte soubor `.apk` z [posledního vydání](https://github.com/mbiolek/prehrajto-android/releases/latest) a otevřete ho v zařízení.
Android se poprvé zeptá na povolení instalace z neznámých zdrojů. Další verze už nabídne aplikace sama.

## Seriály

Hledání seriálu ukáže jednu stránku se sériemi a díly popořadě. Díly každé série se dohledají na webu po jejím otevření.
Pozná se zápis S05E03, 5x03 nebo 5. série 3. díl. Díly bez čísla série zůstávají mezi ostatními nálezy.

## Plakáty a popisy

Plakáty, hodnocení a tipy dodává databáze [TMDB](https://www.themoviedb.org) přes prostředníka na Cloudflare.
Ten dostává názvy filmů, na které se aplikace ptá, a neukládá je. Když neodpovídá, použije se vlastní klíč nebo Wikipedie.
Aplikace používá TMDB API, ale TMDB ji neschválila ani nepodporuje.

## Sestavení

`node sestavit.js` (stačí Android Studio s platformou 35). Podpisový klíč se vytvoří ve složce `podpis`, která do repozitáře nepatří.
