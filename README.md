# Daybreak – budilnik sa radiom i prognozom

Android budilnik (Android 8+): alarmi, buđenje uz internet radio, vremenska prognoza, tajmer, štoperica i noćni ekran.

## Kako dobijam APK
Svaki push na `main` pokreće GitHub Actions (**Actions → Napravi APK**). Kad se završi (~5 min), APK je u **Releases** kao `Daybreak-N.apk` – otvori sa telefona i instaliraj.
Može i ručno: Actions → Napravi APK → Run workflow.

## Štednja baterije
- Alarmi se zakazuju kao sistemski budilnik (`setAlarmClock`) – zvone tačno i u Doze režimu, bez ikakvog procesa u pozadini.
- Servis radi samo dok alarm zvoni ili dok slušaš radio.
- Prognoza (Open-Meteo) se osvežava najviše na 3 sata, samo kad otvoriš aplikaciju.
- Noćni ekran je potpuno crn; ekran ostaje upaljen samo ako je telefon na punjaču.
- Ako nema interneta kad alarm zazvoni, umesto radija pušta se ugrađeni zvuk alarma.

## Prvo pokretanje
Dozvoli obaveštenja, tačne alarme i prikaz preko zaključanog ekrana (aplikacija pokazuje dugmad za to).

Radio stanice: radio-browser.info. Prognoza: open-meteo.com. Oba besplatna, bez ključa.
