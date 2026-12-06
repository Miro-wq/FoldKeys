# FoldKeys

Tastatură PC (Esc, Tab, Caps, Ctrl, Alt, săgeți) pe jumătatea de jos a ecranului + touchpad în dreapta,
pentru Samsung Galaxy Z Fold 5 deschis. Proiect personal, fără Play Store.

## Cum îl pui pe telefon

1. Android Studio → **Open** → alege folderul `FoldKeys` → așteaptă **Gradle Sync**
   (acceptă instalarea Android SDK 34 dacă o cere).
2. Pe telefon: Setări → Despre telefon → Informații software → apasă de 7 ori **Număr versiune**
   → apoi Opțiuni dezvoltator → pornește **Depanare USB** (sau Depanare wireless).
3. Conectează telefonul, apasă ▶ **Run** în Android Studio.
   (Alternativ: Build → Build APK(s) și instalezi `app-debug.apk` manual.)
4. Deschide aplicația **FoldKeys** și urmează cei 3 pași de pe ecran:
   activează tastatura → selecteaz-o → pornește serviciul de accesibilitate.

Dacă ai instalat APK-ul manual și comutatorul de accesibilitate e gri („Setare restricționată"):
Setări → Aplicații → FoldKeys → ⋮ → **Permite setările restricționate**.

## Gesturi touchpad

| Gest | Acțiune |
|---|---|
| 1 deget | mută cursorul (cu accelerație) |
| tap | click |
| atingere lungă | click lung |
| tap + ții apăsat și miști | drag |
| 2 degete | scroll |
| tap cu 2 degete | Înapoi (Back) |

Modificatorii (Shift, Ctrl, Alt, AltGr) sunt „one-shot": îi apeși, apoi apeși tasta (ex. Ctrl, apoi C).
Diacritice: **AltGr** + a / q / i / s / t → ă â î ș ț (cu Shift: majuscule).

## Structura

- `KeyboardService.kt` – tastatura (IME): layout, taste, modificatori
- `TouchpadView.kt` – zona touchpad și gesturile
- `CursorService.kt` – serviciu de accesibilitate: desenează cursorul și trimite tap/scroll/drag
- `MainActivity.kt` – ecran de setup, sensibilitate, înălțime tastatură

## Limitări cunoscute

- Touchpad-ul și cursorul apar doar cât timp tastatura e afișată (ca orice tastatură Android).
- Cursorul trimite gesturi (nu un mouse real): scroll-ul e în pași, fără „fling".
