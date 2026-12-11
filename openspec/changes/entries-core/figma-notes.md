# Figma notes for the 4a screens (task 4.1)

Read on 2026-12-10 from the private Figma file (key `qNhjiT65CbtJ0hRhKCob18`, single page `Kyuri-Vault`). The specs win over the design where they disagree; each disagreement is listed in "Divergences".

Before building a screen, call `get_design_context` on its node (load the `figma-design-to-code` skill first) and use the screenshot as the visual target. Icons are exported as vector drawables into `app/src/main/res/drawable/`; never reference Figma asset URLs at runtime.

## Nodes

| Screen | Node | Notes |
|---|---|---|
| Vault (list) | `12:84` | Section "Home" |
| Vault (empty) | `19:1277` | Section "Seguridad - Flujos", frame "Vault - Vacío" |
| Register Login | `12:205` | Section "Register" |
| Register Card | `12:129` | |
| Register Wi-Fi | `12:155` | "Register - Network" |
| Register Note | `12:183` | |
| Detail Login | `12:311` | Section "Detail" |
| Detail Card | `12:333` | |
| Detail Wi-Fi | `12:357` | |
| Detail Note | `12:379` | |
| Components | `12:2` Item, `12:49` Icon (Login, Card, Network, Note), `12:65` Tile (Default, Selected), `12:70` Insert Field (Default, Secret), `12:400` Field (Default, Secret) | |

## Tokens (mapped to the existing theme)

- Background `#F6F3EC` = `KyuriColors.Background`. Cards, fields and the search box are white with an 8 dp corner radius.
- Green `#5EDC6C` = `KyuriColors.ConfirmGreen`: selected tile, primary button "Guardar", create FAB, the detail type icon background.
- Grey `#D9D9D9` = `KyuriColors.KeyGrey`: detail field background, lock button, placeholder.
- Labels and hints `#9D9D9D` and `#C5C5C5`; footer `#808080`. Add them to `KyuriColors` with names, do not inline hex values. Check contrast against the background (4.5:1). `#C5C5C5` and `#D9D9D9` text on white fail it: use the closest darker grey that passes, and note it here.
- Outline green `#2F7A2A`: the "Eliminar" (Delete) button border and text.
- Type: Host Grotesk (`HostGrotesk`) for UI text: titles ExtraBold 24 sp, item names Bold 14 sp, labels Medium 12–14 sp. JetBrains Mono (`JetBrainsMono`) for field values (16 sp) and the footer (12 sp).
- Spacing: 16 dp screen padding and 16 dp vertical gap; 12 dp between list items; fields with 12 × 8 dp padding.

## Vault

- Title "Bóveda", search box with a search icon and the hint "Buscar en bóveda" ("Search the vault").
- Item (`12:2`): round type icon (44 dp, background `#F6F3EC`), name, a second line, and a type label on the right ("Usuario", "Tarjeta", "Red", "Nota").
- Bottom: the round grey lock button at the left and the green "+" FAB at the right. The black tab bar between them (Vault, Generator, Security) waits for change 4c: leave the space empty.
- Empty state: grey circle, "Tu bóveda está vacía" ("Your vault is empty"), "Guarda tu primer registro: login, tarjeta, Wi-Fi o nota segura. Todo se cifra en este dispositivo." ("Save your first entry: login, card, Wi-Fi or secure note. Everything is encrypted on this device."), and a black full-width button "Agregar registro" ("Add entry").

## Register

- Back arrow, title per type ("Nueva credencial", "Nueva tarjeta", "Nueva red", "Nueva nota segura").
- "Selecciona un tipo" ("Choose a type") and four tiles: "Usuario", "Tarjeta", "Red", "Nota"; the selected one is green with white text.
- Fields: grey label above a white box; values in JetBrains Mono.
- The password field shows a regenerate icon and an eye icon. In 4a there is no regenerate icon (change 4c). The eye toggles the visibility of what the user is typing in this form (`OutlinedSecureTextField` obfuscation mode); it never reads a stored secret.
- No strength bar in 4a (change 4c).
- Bottom: green "Guardar" (Save) button and the footer "AES-256-GCM · IV único por entrada" ("AES-256-GCM · unique IV per entry").

## Detail

- Back arrow. The edit pencil at the top right waits for change 4b: not shown in 4a.
- Header: green round type icon, the name (ExtraBold 24 sp) and the type label below it.
- Fields on grey boxes: small label, value in JetBrains Mono. Secrets show dots.
- In 4a there is no eye, no copy icon, no "Ver un secreto requiere de autorización" ("Viewing a secret requires authorization") note, no copy timer and no strength bar (changes 4b and 4c).
- Bottom: "Modificado 3 dic 2026 · AES-256-GCM" ("Modified 3 Dec 2026 · AES-256-GCM") and the outlined "Eliminar" (Delete) button.

## Decisions on the former divergences (user, 2026-12-10; Figma already updated)

1. **Type filter:** the row "Filtro por tipo" (node `36:1263`) under the search box, with Tile instances "Todos" (Selected), "Usuario", "Tarjeta", "Red" and "Nota".
   - Single choice, "Todos" by default; combined with the search (type and text).
   - Hidden while the vault is empty.
   - No results: "Sin resultados" with "Limpiar filtros", built with the existing styles; this state has no frame.
   - Each chip is selectable, announces its selected state, and has a 48 dp touch target over the 35 dp chip.
2. **Item second line:** the subtitle (Figma shows a username, "•••• 4417" and "WPA3"); the Discord note keeps "Modificado <fecha>".
   - Login: the username; when it is empty, "Modificado <fecha>".
   - Card: "•••• " and the last 4 digits; the SDK only ever exposes those 4 digits in the summary.
   - Wi-Fi: "WPA3", "WPA2", "WEP" or "Abierta".
   - Note: always "Modificado <fecha>", never an excerpt.
   - Dates use the device's locale format.
   - The search does not look at the subtitle, except a Login's username.

Re-read node `12:84` with `get_design_context` before building the Vault screen: it changed after these notes were first written.
