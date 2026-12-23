# Design standards

**The source of truth for how MG4 Drive Screen looks.** [SPEC.md](SPEC.md) says what each screen shows and does, and where the
values come from.

- If the app, a mockup, SPEC.md or a comment in the code differs from this file, this file is right and the other is a bug.
- A design change starts here: mockup, the user's OK, then this file and the app in the same commit, with new pictures.
- Something this file doesn't cover is asked, not invented, and then written down here.
- The section numbers are cited in the code and the tests: add at the end, don't renumber.
- It covers every screen of the app. Not covered: MG4 Rescue and SAIC's own screens.

**Status, 2026-12-23:** built in 5.53, every screen; seen in the car the same day, all but the volume card and the pages with a cable in. Section 12 lists what is open. The pictures are the
app on the emulator, with made-up values.

The one idea behind all of it: **the same role looks the same everywhere, and nothing moves when a value changes.**

The pictures carry a grid: red = the 12 columns, green = every 8 px. The grid tints the colours; the true ones are in
section 6.

![Driving](std_driving.png)

Contents: 1 Grid · 2 Heights · 3 Corners, lines and icons · 4 Text · 5 Numbers and units · 6 Colours · 7 Plates and buttons ·
8 Taps · 9 Movement and attention · 10 The driving screen · 11 Cards, reverse view, pages and panel · 12 Not settled yet ·
13 Checklist · 14 Decisions not to reopen

## 1. Grid

| | |
|---|---|
| Screen | 1920 × 720 px |
| Frame | 32 px empty on all four sides: content lives in x 32–1888, y 32–688 |
| Columns | 12, each 140 px wide |
| Gutter | 16 px between columns |
| Vertical unit | 8 px: tops, bottoms and baselines of rows sit on multiples of 8 |

| Column | 1 | 2 | 3 | 4 | 5 | 6 | 7 | 8 | 9 | 10 | 11 | 12 |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| starts | 32 | 188 | 344 | 500 | 656 | 812 | 968 | 1124 | 1280 | 1436 | 1592 | 1748 |
| ends | 172 | 328 | 484 | 640 | 796 | 952 | 1108 | 1264 | 1420 | 1576 | 1732 | 1888 |

In code: `colStart(n)` and `colEnd(n)`. Never type a column's x by hand.

- **Across:** everything starts at a column's start or ends at a column's end. What counts is the visible edge of the character,
  not the empty space the font adds beside it. Exceptions: text centred on its plate, a graph's name centred under it, text
  inside a panel (one gutter in), and the page names (x 64, after the current page's bar).
- **Down:** rows are separated by 32 px. Exceptions: 48 above the energy bar, where the peak markers stand; more where a row
  stands on the frame; 16 between things that belong together (the climate card's cross, a graph and its captions, a heading
  and its buttons).
- The last row stands on the frame: a plate's bottom, or the baseline of a text, is y 688. Only the tails of letters (g, p, y)
  hang below it. The log's last baseline is 664: its lines are 32 px apart, not placed from the frame.

## 2. Heights

| Name | Height | Used for |
|---|---|---|
| LINE | 32 | a line of small text; also the space between rows |
| COMPACT | 48 | small switches (the graph's refresh rate) |
| ROW | 56 | rows in a list, table or panel; the climate card's bottom buttons |
| CONTROL | 64 | gears, fog, climate plates, energy bar, service panel buttons |
| BLOCK | 112 | large buttons on the pages and the climate card, page names |

A new element takes one of these. The Custom bars (24 / 44 / 64) and the level steps on cards (24) are drawings, not rows. Large
digits fit them: size 80 is 56 px tall (ROW), size 160 is 112 px tall (BLOCK).

## 3. Corners, lines and icons

| Name | Radius | Used for |
|---|---|---|
| SMALL | 6 | Custom setting bars, level steps on cards |
| MEDIUM | 12 | plates, buttons, panels, energy bar |
| LARGE | 24 | cards over the screen: volume, temperature, fan, climate |

Not covered: icons, the phone's signal and battery, the bar beside the current page (8 px wide, round ends), the car outline when
reversing.

**Lines**

| Width | Colour | Used for |
|---|---|---|
| 2 | TICK | a graph's zero and scale lines, a card's outline |
| 2 | DIM, ASPHALT where the fill covers it | the energy bar's ticks |
| 3 | AMBER / BLUE | the curve of the Consumption graph |
| 4 | ASPHALT | between the groups of rows in the service panel |

No other lines. Space separates things, not lines.

**Icons** are line drawings in one colour, never filled, with round ends: drawn in a box of 40 × 32 with 3 px strokes (arrows 4), then
1.2 × larger, centred on the plate. − and + are 24 px wide, 4 px thick. Two exceptions: the green handset (filled, 40 px tall), and
the CarPlay / Android Auto icon, which is the car's own picture. Icons in use: rear fog, A/C,
recirculation, front and rear demister, arrows; everything else is a word.

## 4. Text

Two fonts:
- **Barlow Semi Condensed 600** for numbers, buttons, captions, the panel's rows and the drive words. Digits all have the same width
  (`tnum`).
- **Barlow 500** for labels, units, page names, sentences and the log.

| Size | Digit height (flat digits; round ones 2 % more) | Font | Role |
|---|---|---|---|
| 360 | 252 | Semi Condensed | the one main number: power, or the distance when reversing |
| 160 | 112 | Semi Condensed | the value on a card |
| 112 | 78 | Semi Condensed | main values: speed, %, range, charging time; the top number of the pages |
| 80 | 56 | Semi Condensed | readouts: temperatures, fan, a value under its heading; clock; drive mode and regen words |
| 56 | 39 | Semi Condensed | a value between − and +, a time that can only be read; table figures; battery health and cell gap; gears |
| 40 | 28 | Barlow | labels, headings, units, page names, phone name, sentences, the "›" of a list row |
| 32 | 22 | Semi Condensed | text on buttons and plates, graph captions and scale numbers, service panel rows |
| 26 | 18 | Barlow | the log, nothing else |

- Same role, same size, on every screen. If a text doesn't fit, shorten the text or give it more columns; don't invent a size.
- 26 is for reading while parked, never for something needed while driving.
- Only 360 has tighter letter spacing (−6 px).
- To centre a line of text on y, put its baseline 0.35 × its size lower: 32 → 11, 40 → 14, 56 → 20, 80 → 28, 112 → 40.

**Words**
- As few characters as can be understood: one word for a label or a button. A sentence only while parked, and only when there is
  nothing else to show there.
- Capital first letter, the rest small ("Charge limit"). Small letters for a name in a unit's place (`batt`, `clnt`, `out`,
  `set`, `fan`, `min`, `hour`). All capitals only for abbreviations (ADB, DC) and for
  `AUTO`, `ECO`, `LO`, `HI`, `1PD`, as on the car.
- `min` and `hour`, never "h". `Acc` for the car's "AC and other".
- Text too long for its place is cut with "…". It never wraps, shrinks or runs into its neighbour.

## 5. Numbers and units

**The number ends a column, the unit starts the next one.** The gutter between them is the space.

| Number ends | Unit starts | On the driving screen | On the pages, last row |
|---|---|---|---|
| col 3 | col 4 | | Battery |
| col 5 | col 6 | kW | To limit (Range when nothing is discharging) |
| col 7 | col 8 | km/h (or min / hour while charging), fan | Added, or Used |
| col 9 | col 10 | %, batt, set | Current |
| col 11 | col 12 | km, clnt, out | Voltage |

- **The degree sign is not part of the number.** It goes to the top of the unit's column, above the unit, in the number's
  colour. On the climate and temperature cards the unit itself is "°C", in haze like every unit.
- **Words in a number's place** (LO, HI, Off, and A for automatic fan) follow the same rule, without a degree sign.
- **Only one column free** (the charge limit between − and +): the unit ends the column, the number ends 16 px before it.
- **Many figures with one unit** (a table, a graph's scale): the figures end their column without a unit. It is said once: at the
  table's top left, or by the big number above the graph.
- **A time to read, without a unit** (the charging schedule's start and end) starts its column, under its heading.
- **No jumping:** a last digit is always placed as if it were a 0. So a number ending in 1 stops a few px short, and that is
  right: closing the gap would make the number move with every change.
- **A heading** stands above the number and ends where the number ends. A heading over buttons starts where they start.
- **Unknown** is "–" in haze, in the number's place, without a degree sign; the unit stays. Never 0. The same for an unknown drive
  mode or regen word. With power unknown the energy bar is empty. A climate switch that can't be read looks off.
- **Nothing to show** (the fan with the climate off) is "–" too.
- **An old value is not shown as if it were new.** Two exceptions, both from the OBD dongle, which answers slowly: battery and
  coolant temperature up to 30 s old, and battery health and cell gap, which hardly change, as last read since the app started.
- **From the dongle and never answered:** hidden with its label, not "–". A car without a dongle shows no trace of it.
- **Minus** is the real minus sign "−", not a hyphen. Power has no sign: its colour and the bar's side say the direction.
- **Rounding:** to the nearest whole number. One decimal where whole numbers say too little: consumption (kWh/100 km), and
  on Charging and Discharging the power, energy and current while they are under 10 (3.4 kW, but 85 kW).
- **Time left** is in min under an hour, then h:mm with "hour". On the driving screen it is whole hours from 10 hours on
  (17:02 becomes 17, 10:40 becomes 11): h:mm would run into "kW" there.

Before a number gets its place, try its widest value: 150 kW, 200 km/h, 100 %, 999 km, −40°, 9:59 hour, and on
Charging and Discharging 17:02 hour.

## 6. Colours

![Palette](colour_palette.png)

| Name | Value | Role |
|---|---|---|
| ASPHALT | `#1A1D21` | background; text on a white or amber plate; lines on a filled bar or graph and inside a panel |
| KERB | `#262A30` | plates, buttons and panels at rest; the empty part of a bar; unlit reverse zones |
| TICK | `#3A4048` | thin lines on the background: a graph's zero and scale lines, a card's outline |
| DIM | `#4F5660` | off or unavailable, and not to be tapped; unlit steps; ticks on the empty bar; an unlit plate while pressed |
| HAZE | `#8B939C` | labels, units, headings, captions, "–"; a switch that is off, or a page, that you can tap; the far reverse zones (6–7); a white plate while pressed |
| WHITE | `#F4F5F0` | values, the current page, an active plate; the log |
| AMBER | `#F5A623` | energy leaving the battery; heating (climate card); something needs attention |
| BLUE | `#2D6CDF` | energy entering the battery; cooling (climate card) |
| RED | `#E5483A` | an obstacle in the closest zone, nothing else |
| GREEN | `#37B26C` | a phone call, nothing else |

- No other colour, no gradient, no shadow; only pictures have their own colours (the car's rear, the CarPlay / Android Auto icon).
- **Power** is blue when charging or regenerating and amber when used, on every screen: number, bar, graph and table.
- **The set temperature** is amber when it asks for heating, blue for cooling, white for neither, only on the climate card, whose
  up and down arrows have the same two colours. On the driving screen it is white like the temperatures around it: there blue and
  amber mean energy.
- **Reversing:** a sensor's band is red in zone 1 (the closest), amber in 2–3, white in 4–5, haze in 6–7. The distance always has the
  closest sensor's colour, white where that is haze. Only when no sensor is lit does the distance itself decide: red under 30 cm,
  amber under 60.
- **For a switch or button that is off: HAZE if you can tap it, DIM if you can't.** DIM is hard to read on purpose (contrast 2.3,
  1.9 on KERB): never use it for something the driver needs to read or find.
- Amber as "needs attention" is for screens used while parked: the service panel, and Discharging's line that the battery is
  too low. On the driving screen amber is only energy leaving, or an obstacle when reversing.
- Contrast on ASPHALT: WHITE 15.4, AMBER 8.3, GREEN 6.2, HAZE 5.4, RED 4.3, BLUE 3.5. So never BLUE for text smaller
  than size 56.
- The app looks the same day and night. Brightness is left to the car.
- Behind a card the screen is darkened with 55 % ASPHALT, with or without blur.

## 7. Plates and buttons

| State | Plate | Text or icon |
|---|---|---|
| on, or selected | WHITE | ASPHALT |
| can be tapped | KERB | WHITE |
| off, can be tapped: fog | none | HAZE |
| off, can be tapped: climate card | KERB | HAZE |
| off, only shown: gears and climate plates on the driving screen | none | DIM |
| takes no taps, now or yet: only the word on the button ("Wait…" during a restart) | KERB | DIM |
| a value that can only be read | none | WHITE, size 56 |
| waiting for a second tap | AMBER | ASPHALT, "Confirm" (in a list row: amber text, no plate) |

- A button says what the tap will do: "Stop" while charging, "Start" when not.
- In a list, "›" at the end of a row means a tap does something. So does "›" after a graph's name.
- **A second tap is asked** (within 3 s) only for what can't be undone at once: Restart, resetting the power bar, switching ADB off, changing
  the Home app. Nothing used while driving asks.

## 8. Taps

**Everything that can be tapped answers, at once and visibly.**

- The plate flashes at once and fades in 0.4 s: an unlit one turns DIM, a white one turns HAZE. The system click plays with it, if touch
  sounds are on.
- A target without a plate gets one while it flashes (page names, Close, % and range). The graph flashes its name. The CarPlay /
  Android Auto icon dims instead: it is a picture.
- It flashes even when the car doesn't answer: the tap was seen.
- If the tap closes the screen, the flash is shown first.
- A tap counts if the finger lifts on the target it started on, however much it shook in between.
- The gears answer only the third tap: one or two are not meant for them.
- Something that isn't switched on yet doesn't flash, and is DIM.
- The area that takes the tap is at least 96 px (12 mm) high, also when the drawing is smaller, and moves with the drawing.
  Where neighbours are closer than that, they share the space between them.

## 9. Movement and attention

**Flashes: four patterns, no others,** all on one curve: the bell of the sleep light on Apple's laptops (`RegenFlash.bell`). It swells
quickly and rests longer at the low end. Nothing switches hard on or off. To see them move: [flashes.html](flashes.html).

| Pattern | Means | Timing | Used for |
|---|---|---|---|
| one flash of the plate | the tap was seen | at once, fades in 0.4 s | everything that can be tapped (section 8) |
| the plate swells three times | the car ignored the tap | 0.5 s each | rear fog, charge limit, AC current |
| the word swells | something just changed | once a second, 15 s | regen is back |
| the word breathes | something is true for now | 5 s a breath, as long as it lasts | regen "Off" |

Slow = a state, fast = something just changed.

**The car ignored a tap:** an unlit plate swells to WHITE and its text or icon to ASPHALT; a white one (fog on) swells the other way, to
KERB and HAZE. For rear fog, the charge limit and the AC current, when the car still has another value 1.5 s after the tap. Of
several quick taps only the last is checked.

**Something changed that the driver may want to act on:** the text itself swells between HAZE and WHITE, so it can be read at every
moment. No plate behind it, no sound. It stops early when the driver has set it: the regen level or 1PD changes.

Used for regen coming back: when regen goes from "Off" to a level, the regen word flashes, so the driver knows it can be
set again. Not when the word becomes 1PD: that is the driver's own choice. **The app never switches 1PD on by itself.** It
would change how the car slows down without the driver asking.

**Something the driver should keep in mind while it lasts:** the text breathes between WHITE and HAZE for as long as it is true.
Used for regen "Off": lifting off won't slow the car as usual.

**Other movement**

| What | How |
|---|---|
| energy bar | glides to each new reading, about 0.1 s; its number changes 10 times a second |
| volume, temperature and fan card | there at once, stays 1 s after the last change, fades in 0.25 s |
| climate card | fades and grows in (0.15 s, from 96 %), fades out (0.12 s); closes by itself after 8 s without a touch |
| changing page or graph | at once, no slide |

Nothing else moves. No sound of our own.

## 10. The driving screen

| Rows (y) | Height | What |
|---|---|---|
| 32–288 | 256 | gears (4 × 64), power, fog, phone, clock; main values with baseline 288 |
| 336–400 | 64 | energy bar |
| 432–496 | 64 | drive mode from col 1, regen from col 4, battery and coolant temperature under % and km, baseline 496 |
| 528–592 | 64 | empty for now (user, 2026-12-23). If something ever goes here, only what needs the driver, one at a time, white, gone when it is over |
| 624–688 | 64 | six climate plates in cols 1–6; fan, set, out, baseline 688 |

So under the bar there are three equal steps of 96 px: 32 empty, 64 for a row.

**Top band**

| What | Where |
|---|---|
| Gears | col 1, four 64 px cells from y 32 |
| Power | ends col 5, digits y 36–288; kW from col 6 |
| Fog | plate in col 6, y 32–96. Shown only while the lights or the fog light are on |
| CarPlay / Android Auto icon | 40 × 40, x 1060–1100, y 48–88. Only while such a phone is connected |
| Phone signal, battery | signal from the start of col 8: 5 bars, 8 px wide, 4 apart, 8 to 40 tall. Battery ends col 8: 60 × 28, 5 segments. Bottoms on y 88. During a call the green handset takes the signal's place |
| Phone name | from col 9, baseline 88, cut with "…" before the clock. WHITE when the phone plays the sound, HAZE when not |
| Clock | ends col 12, baseline 88 |

No phone: its place stays empty.

**What can be tapped**

| Target | Area (x, y) | Does |
|---|---|---|
| Gears, three times | 24–180, 0–304 | opens the service panel |
| Fog | 804–960, 0–128 | switches the rear fog light |
| CarPlay / Android Auto icon | 1032–1128, 0–112 | opens it |
| % and range | 1272–1896, 168–304 | opens the pages |

Nothing else, the climate plates included: they only show. Slides work anywhere on the screen: one finger sideways for the volume, two
sideways for the temperature, two up or down for the fan (SPEC.md).

![Tap areas](std_taps.png)

**Battery and coolant temperature** come from an OBD dongle. Both are hidden, labels too, while it doesn't answer (30 s without
a reading): nothing else moves. "–" is for one of the two that can't be read. They show whenever the car is on, also while charging.

**Energy bar, driving**
- Zero is fixed at the start of col 5. Use fills to the right in amber, regen to the left in blue.
- One kW is equally long on both sides. The scale is the largest one at which both learned limits fit.
- A tick every 50 kW on both sides, moving with the scale: 2 px wide, 28 px tall, DIM on the empty bar, ASPHALT where the fill covers it.
  None with less than 10 kW of bar after it.
- The highest use and regen of this drive are small triangles above the bar, pointing down at it, 16 × 12 px, y 322–334.
- The fill has a straight end; only the bar's own ends are round.

**Energy bar, charging** shows the battery % from the left end, blue while energy flows in and white when it doesn't. A
charge limit under 100 % is a triangle above the bar, in the bar's colour. The time to the limit takes the speed's place.

**Drive mode** is a word: Eco, Normal, Sport, Snow. For Custom, three groups of bars take its place, one per setting in cols 1–3 (power,
steering, brake pedal): 3 bars of 32 px, 8 px apart, 24 / 44 / 64 px tall. If the settings can't be read, the word "Custom" returns.

**Regen** is a word: Low, Medium, High, Adaptive, 1PD, Off. No symbol. "Off" breathes (section 9).

![Charging](std_charging.png)

## 11. Cards, reverse view, pages and panel

**Cards** (volume, temperature, fan): ASPHALT with a 2 px TICK outline, 32 px inside space, over the darkened screen. The title is
top left on baseline 400, the value (digits y 384–496) ends col 7, its unit starts col 8, and the level steps run along the bottom, WHITE and DIM: 24 px tall, 6 px
apart. The card stands at x 624–1296, y 336–592: from the energy bar's top to 32 above the climate row. The whole screen behind it
is blurred and dark for as long as it is up.

![Volume card](std_card.png)

**Climate card:** the same style, x 468–1452, y 104–624, in the middle of the screen. The arrow buttons form a cross in cols 4–7
as on the wheel's joystick, AUTO in the middle: rows of 112 px at y 136, 264 and 392. The temperature stands beside the top row, the
fan beside the bottom one: numbers end col 8, units start col 9, digits as tall as the buttons. Six switches of 56 px stand in cols 4–9
at y 536–592.

![Climate card](std_climate.png)

**Reverse view:** the gears stay; the distance stands where the power stands, "cm" where "kW" stands; a note ("Nothing behind",
"Sensors off") ends col 5 on baseline 368. The car stands on cols 9–10 with its bumper on y 432, the sensor bands reach down to
y 688 under cols 7–12: 7 bands of 16 px for each of the 4 sensors, 8 px apart, one lit per sensor. How the bands are constructed is in
SPEC.md.

![Reverse](std_reverse.png)

**Pages** (Statistics, Charging, Discharging): page names in cols 1–2, content in cols 3–12. The names are 112 px high with 32
between them, Close stands on the frame. The current page is white with a bar at its left; the others and Close are haze.
All three pages share these rows:

| Rows (y) | Height | What |
|---|---|---|
| 32–144 | 112 | the number now, ending col 4, with its two labels from col 5. Charging and Discharging: start/stop col 6, lock/unlock col 7, the limit's name ending col 9, − col 10, value col 11, + col 12. Statistics: battery health and cell gap from col 7 (numbers end col 8, units col 9, only with an OBD dongle), "Heating" (the battery's) ending col 10, its two buttons cols 11–12 |
| 176–448 | 272 | the graph, cols 3–12, with one scale line (below) |
| 464–512 | 48 | under the graph: its beginning at the left (or the refresh rates, cols 3–5), its name in the middle, "Now" at the right |
| to 688 | | Charging and Discharging: five values, headings on baseline 600, values on 688. Statistics: a table, headings on 576, lines on 632 and 688, figures ending cols 6, 8, 10 and 12 |

**Graphs:** the newest is always at the right. Amber above the zero line, blue below it, on Statistics; blue for a charge and amber for a
discharge, standing on the zero line. A line between measured points is curved but never passes beyond a point: it may not
invent a peak.

**Scale:** every graph has one thin TICK line at a round value (the biggest of 1, 2, 5, 10, 20, 50 … up to 70 % of the graph's
height). It turns ASPHALT where the graph covers it, as the energy bar's ticks. Its number is size 32, HAZE, and ends col 2: never
in the graph, which would run through it. No unit: the big number at the top has it.

**A graph you can tap** has "›" after its name: on Statistics it shows the other graph, on Charging the AC current's buttons in the
graph's place, and "Show the graph ›" goes back. The five values stay.

With no cable in, Charging shows its settings instead of the graph and values: buttons at y 320–432 and 576–688, level with the
third page name and Close, their headings 16 above. Discharging keeps the five values and explains itself in the graph's place: three lines, 56 apart, the
middle one level with the page name (baselines 334, 390, 446), so they stand in the middle of the empty space, not at its top.

![Statistics](std_statistics.png)
![Live charge](std_live_charge.png)
![Charging, no cable in](std_charging_page.png)
![Discharging](std_discharging.png)

**Service panel:** covers the whole screen. The log in cols 1–7, 20 lines, 32 px each, baselines y 56–664. The status rows in cols 8–12, y 32–440: 7 rows of
56 px in three groups, names one gutter into col 8, values from col 9. Buttons one column each (y 472–536; Restart alone at
y 624–688).

![Service panel](std_panel.png)

## 12. Not settled yet

**To be looked at in the car**
- BLUE at size 80 in bright sun. The user kept it over the lighter `#5A8FF0` (contrast 5.3).
- Blue table figures on Statistics are size 56, the smallest blue there is: same check.
- That the car really dims this screen at night.

The app follows this file everywhere else we know of. Where it turns out not to, it is listed here until the user has decided which
one changes.

## 13. Checklist for a new or changed screen

1. Draw a mockup first, with the grid over it: `sh design/gridov.sh in.png out.png "<y lines>"`.
2. Is everything on a column edge, inside the frame, and on the 8 px unit?
3. Does each height, corner, line, size and colour come from the tables above, for the same role?
4. Do the widest values fit, and does anything move when they change?
5. What does it show when the value is unknown, or the dongle is missing?
6. Does every tap target answer, and is its area at least 96 px high (or shared with its neighbours)?
7. Can a word be shorter, or go?
8. After the user's OK: is this file changed too, and are its pictures (`std_*.png`) new?

## 14. Decisions not to reopen

Tried or proposed, and settled by the user. Bring one back only with something new, such as what the car itself shows.

| Decided | Instead of | Why |
|---|---|---|
| Drive mode and regen are words | symbols or bars for the regen level | the words explain themselves |
| Custom is three groups of bars | the word "Custom" | the settings are what matters |
| The set temperature is white on the driving screen | amber / blue, as on the climate card | out of place among white temperatures; colour there means energy |
| Fan, set, out in this order | out, set, fan | the temperatures stand under each other |
| Peak markers above the bar | under it | |
| Regen "Off" breathes the whole time | a few breaths | it matters for as long as it lasts |
| Regen coming back is only shown | the app switching 1PD on | dangerous |
| The refresh rates in Hz | seconds or minutes | |
| The graph's newest at the right | at the left | |
| "kWh" once per table | after every figure | too many of them |
| The reverse distance follows the closest sensor | its own limits in cm | number and bands must never disagree |
