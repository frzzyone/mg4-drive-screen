# Design standards

The rules every screen of the app follows. [SPEC.md](SPEC.md) says what each screen shows and does; this file says how
it must look. Where the two differ, this file wins.

**Status, 2026-12-23:** built in 5.53, every screen, and reviewed twice by Fable; not tried in the car yet. Section 12 lists what is not settled.
The pictures are the app on the emulator, with made-up values.

The one idea behind all of it: **the same role looks the same everywhere, and nothing moves when a value changes.**

The pictures carry a grid: red = the 12 columns, green = every 8 px. The grid tints the colours; the true ones are in
section 6.

![Driving](std_driving.png)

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

- Everything starts at a column's start or ends at a column's end. Exceptions: text centred on its plate, a graph's name
  centred under it, text inside a panel (one gutter in), and the page names (x 64, after the current page's bar). What counts is the visible edge of the character, not
  the empty space the font adds beside it.
- Rows are separated by 32 px. Exceptions: the empty band above the climate row (section 10); on the pages, more where a row stands
  on the frame; 16 between things that belong together:
  the climate card's cross, a graph and its captions, a heading and its buttons.

## 2. Heights

| Name | Height | Used for |
|---|---|---|
| LINE | 32 | a line of small text; also the space between rows |
| COMPACT | 48 | small switches (the graph's refresh rate) |
| ROW | 56 | rows in a list or panel; the climate card's bottom buttons |
| CONTROL | 64 | gears, fog, climate plates, energy bar, service panel buttons |
| BLOCK | 112 | large buttons on the pages and the climate card |

A new element takes one of these. The Custom bars (24 / 44 / 64) and the level steps on cards (24) are drawings, not rows. Large digits fit them: size 80 is 56 px tall (ROW), size 160 is 112 px tall (BLOCK).

## 3. Corners

| Name | Radius | Used for |
|---|---|---|
| SMALL | 6 | Custom setting bars, level steps on cards |
| MEDIUM | 12 | plates, buttons, panels, energy bar |
| LARGE | 24 | cards over the screen: volume, temperature, fan, climate |

Not covered: icons, the phone's signal and battery, thin strokes with round ends, the car outline when reversing.

## 4. Text sizes

Two fonts:
- **Barlow Semi Condensed 600** for numbers, buttons, captions and the drive words. Digits all have the same width (`tnum`).
- **Barlow 500** for labels, units, page names, sentences and the log.

| Size | Digit height (flat digits; round ones 2 % more) | Font | Role |
|---|---|---|---|
| 360 | 252 | Semi Condensed | the one main number: power, or the distance when reversing |
| 160 | 112 | Semi Condensed | the value on a card |
| 112 | 78 | Semi Condensed | main values: speed, %, range, charging time; the top number of Statistics and Charging |
| 80 | 56 | Semi Condensed | readouts: temperatures, fan, a value under its heading; clock; drive mode and regen words |
| 56 | 39 | Semi Condensed | a value between − and +; table figures; gears |
| 40 | 28 | Barlow | labels, headings, units, page names, sentences, the "›" |
| 32 | 22 | Semi Condensed | text on buttons and plates, graph captions, service panel rows |
| 26 | 18 | Barlow | the log, nothing else |

- Same role, same size, on every screen. If a text doesn't fit, shorten the text or give it more columns; don't invent a size.
- 26 is for reading while parked, never for something needed while driving.
- Only 360 has tighter letter spacing (−6 px).
- To centre a line of text on y, put its baseline 0.35 × its size lower: 32 → 11, 40 → 14, 56 → 20, 80 → 28, 112 → 40.

## 5. Numbers and units

**The number ends a column, the unit starts the next one.** The gutter between them is the space.

| Number ends | Unit starts | On the driving screen |
|---|---|---|
| col 5 | col 6 | kW |
| col 7 | col 8 | km/h (or min / hour while charging), fan |
| col 9 | col 10 | %, batt, set |
| col 11 | col 12 | km, clnt, out |

- **The degree sign is not part of the number.** It goes to the top of the unit's column, above the unit, in the number's
  colour. On the cards the unit itself is "°C", in haze like every unit.
- **Words in a number's place** (LO, HI, Off, and A for automatic fan) follow the same rule, without a degree sign.
- **Only one column free** (the charge limit between − and +): the unit ends the column, the number ends 16 px before it.
- **No jumping:** a last digit is always placed as if it were a 0. So a number ending in 1 stops a few px short, and that is
  right: closing the gap would make the number move with every change.
- **A heading** stands above the number and ends where the number ends. A heading over buttons starts where they start.
- **Unknown** is "–" in haze, in the number's place, without a degree sign; the unit stays. Never 0, never an old value. The
  same for an unknown drive mode or regen word. With power unknown the energy bar is empty. A climate switch that can't be
  read looks off.
- **Nothing to show** (the fan with the climate off) is "–" too.
- **Minus** is the real minus sign "−", not a hyphen. Power has no sign: its colour and the bar's side say the direction.
- **Rounding:** to the nearest whole number. One decimal where whole numbers say too little: consumption (kWh/100 km), and
  on Charging and Discharging the power, energy and current while they are under 10 (3.4 kW, but 85 kW).
- **Time left** is in min under an hour, then h:mm with "hour". On the driving screen it is whole hours from 10 hours on
  (17:02 becomes 17, 10:40 becomes 11): h:mm would run into "kW" there.
- Short names: `batt`, `clnt`, `out`, `set`, `fan`, `Acc`.

Before a number gets its place, try its widest value: 150 kW, 200 km/h, 100 %, 999 km, −40°, 9:59 hour, and on the
Charging page 17:02 hour.

## 6. Colours

![Palette](colour_palette.png)

| Name | Value | Role |
|---|---|---|
| ASPHALT | `#1A1D21` | background; text on a white or amber plate |
| KERB | `#262A30` | plates, buttons and panels at rest; the empty part of a bar; unlit reverse zones |
| TICK | `#3A4048` | thin lines only: a graph's zero line, a card's outline |
| DIM | `#4F5660` | off or unavailable, and not to be tapped; unlit steps; ticks on the empty bar; an unlit plate while pressed |
| HAZE | `#8B939C` | labels, units, headings, captions, "–"; a switch that is off, or a page, that you can tap; a white plate while pressed |
| WHITE | `#F4F5F0` | values, the current page, an active plate |
| AMBER | `#F5A623` | energy leaving the battery; heating (climate popup); something needs attention |
| BLUE | `#2D6CDF` | energy entering the battery; cooling (climate popup) |
| RED | `#E5483A` | an obstacle in the closest zone, nothing else |
| GREEN | `#37B26C` | a phone call, nothing else |

- Power is blue when charging or regenerating and amber when used, on every screen: number, bar, graph and table.
- The set temperature is amber when it asks for heating, blue for cooling, white for neither, only in the climate popup. On the
  driving screen it is white like the temperatures around it: there blue and amber mean energy.
- Reversing: the distance always has the closest sensor's colour: red in zone 1, amber in 2–3, white beyond.
- **For a switch or button that is off: HAZE if you can tap it, DIM if you can't.** DIM is hard to read on purpose (contrast 2.3, 1.9 on KERB): never use it for
  something the driver needs to read or find.
- Amber as "needs attention" is for screens used while parked: the service panel, and Discharging's line that the battery is
  too low. On the driving screen amber is only energy leaving.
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
| not available yet: only the word on the button | KERB | DIM |
| a value that can only be read | none | WHITE, size 56 |
| waiting for a second tap | AMBER | ASPHALT, "Confirm" (in a list row: amber text, no plate) |

- A button says what the tap will do: "Stop" while charging, "Start" when not.
- In a list, "›" at the end of a row means a tap does something. So does "›" after a graph's name.

## 8. Taps

**Everything that can be tapped answers, at once and visibly.**

- The plate flashes at once and fades in 0.4 s: an unlit one turns DIM, a white one turns HAZE. The system click plays with it, if touch
  sounds are on.
- A target without a plate gets one while it flashes (page names, Close, % and range). The graph flashes its name.
- It flashes even when the car doesn't answer: the tap was seen.
- If the tap closes the screen, the flash is shown first.
- A tap counts if the finger lifts on the target it started on, however much it shook in between.
- The gears answer only the third tap: one or two are not meant for them.
- Something that isn't switched on yet doesn't flash, and is DIM.
- The area that takes the tap is at least 96 px (12 mm) high, also when the drawing is smaller, and moves with the drawing.
  Where neighbours are closer than that, they share the space between them.

## 9. Getting the driver's attention

Four patterns, no others, all on one curve: the bell of the sleep light on Apple's laptops (`RegenFlash.bell`). It swells quickly and
rests longer at the low end. Nothing switches hard on or off. To see them move: [flashes.html](flashes.html).

| Pattern | Means | Timing | Used for |
|---|---|---|---|
| one flash of the plate | the tap was seen | at once, fades in 0.4 s | everything that can be tapped (section 8) |
| the plate swells three times | the car ignored the tap | 0.5 s each | rear fog, charge limit, AC current |
| the word swells | something just changed | once a second, 15 s | regen is back |
| the word breathes | something is true for now | 5 s a breath, as long as it lasts | regen "Off" |

**Something changed that the driver may want to act on:** the text itself swells between HAZE and WHITE, once a second for 15 s, so it can
be read at every moment. No plate behind it, no sound. It stops early when the driver has set it: the regen level or 1PD
changes.

Used for regen coming back: when regen goes from "Off" to a level, the regen word flashes, so the driver knows it can be
set again. Not when the word becomes 1PD: that is the driver's own choice. **The app never switches 1PD on by itself.** It
would change how the car slows down without the driver asking.

**Something the driver should keep in mind while it lasts:** the text breathes, 12 times a minute, for as long as it is
true: it swells to WHITE and rests at HAZE, a bell curve, as the sleep light of Apple's laptops. Used for regen "Off": lifting off
won't slow the car as usual. Slow = a state, fast = something just changed.

**The car ignored a tap:** the plate swells to WHITE three times, 0.5 s each, its text or icon to ASPHALT. For rear fog, the charge
limit and the AC current, when the car still has another value 1.5 s after the tap. Of several quick taps only the last is checked.

## 10. The driving screen

| Rows (y) | Height | What |
|---|---|---|
| 32–288 | 256 | gears (4 × 64), power, fog, phone, clock; main values with baseline 288 |
| 336–400 | 64 | energy bar |
| 432–496 | 64 | drive mode from col 1, regen from col 4, battery and coolant temperature under % and km, baseline 496 |
| 496–624 | 128 | empty (user, 2026-12-23): it keeps driving apart from climate. If something ever goes here, only what needs the driver, one at a time, white, gone when it is over |
| 624–688 | 64 | six climate plates in cols 1–6; fan, set, out, baseline 688 |

The space between rows is 32 px, 48 above the energy bar. The climate row stands on the frame.

**Top band**

| What | Where |
|---|---|
| Gears | col 1, four 64 px cells from y 32 |
| Power | ends col 5, digits y 36–288; kW from col 6 |
| Fog | plate in col 6, y 32–96. Shown only while the lights or the fog light are on |
| CarPlay / Android Auto icon | 40 × 40, x 1060–1100, y 48–88. Only while such a phone is connected |
| Phone signal, battery | signal from the start of col 8, battery ends col 8, bottoms on y 88 |
| Phone name | from col 9, baseline 88, cut with "…" before the clock. WHITE when the phone plays the sound, HAZE when not |
| Clock | ends col 12, baseline 88 |

**What can be tapped**

| Target | Area (x, y) | Does |
|---|---|---|
| Gears, three times | 24–180, 0–304 | opens the service panel |
| Fog | 804–960, 0–128 | switches the rear fog light |
| CarPlay / Android Auto icon | 1032–1128, 0–112 | opens it |
| % and range | 1272–1896, 168–304 | opens the pages |

Nothing else, the climate plates included: they only show.

![Tap areas](std_taps.png)

**Battery and coolant temperature** come from an OBD dongle. Both are hidden, labels too, while it doesn't answer (30 s without
a reading): nothing else moves. "–" is for one of the two that can't be read. They show whenever the car is on, also while charging.

**Energy bar, driving**
- Zero is fixed at the start of col 5. Use fills to the right in amber, regen to the left in blue.
- One kW is equally long on both sides. The scale is the largest one at which both learned limits fit.
- A tick every 50 kW on both sides, moving with the scale: 2 px wide, DIM on the empty bar, ASPHALT where the fill covers it.
  None with less than 10 kW of bar after it.
- The highest use and regen of this drive are small triangles above the bar, pointing down at it, 16 × 12 px, y 322–334.
- The fill has a straight end; only the bar's own ends are round.

**Energy bar, charging** shows the battery % from the left end, blue while energy flows in and white when it doesn't. A
charge limit under 100 % is a triangle above the bar.

**Drive mode** is a word. For Custom, three groups of bars take its place, one per setting in cols 1–3: 3 bars of 32 px, 8 px
apart, 24 / 44 / 64 px tall. If the settings can't be read, the word "Custom" returns.

**Regen** is a word: Low, Medium, High, Adaptive, 1PD, Off. No symbol. "Off" breathes (section 9).

![Charging](std_charging.png)

## 11. Cards, pages and panel

**Cards** (volume, temperature, fan): ASPHALT with a 2 px TICK outline, 32 px inside space, over the darkened screen. The title is
top left, the value ends col 7, its unit starts col 8, and the level steps run along the bottom: 24 px tall, 6 px apart. The card stands at
x 624–1296, y 336–592: from the energy bar's top to 32 above the climate row. The whole screen behind it is blurred and dark until a second after the last change.

![Volume card](std_card.png)

**Climate card:** the same style, in the middle of the screen, y 104–624. Its digits are as tall as the arrow buttons beside them.

![Climate card](std_climate.png)

**Reverse view:** the gears stay; the distance stands where the power stands, "cm" where "kW" stands; a note ends col 5 on
baseline 368. The car's bumper is on y 432, the sensor bands reach down to y 688 under cols 7–12.

![Reverse](std_reverse.png)

**Pages** (Statistics, Charging, Discharging): page names in cols 1–2, content in cols 3–12. The names are 112 px high with 32
between them, Close stands on the frame. The current page is white with a bar at its left; the others and Close are haze.
All three pages share these rows:

| Rows (y) | Height | What |
|---|---|---|
| 32–144 | 112 | the number now, ending col 4, with its two labels from col 5. Charging and Discharging: start/stop col 6, lock/unlock col 7, the limit's name ending col 9, − col 10, value col 11, + col 12. Statistics: battery health and cell gap from col 7 (numbers end col 8, units col 9, only with an OBD dongle), "Heating" (the battery's) ending col 10, its two buttons cols 11–12 |
| 176–448 | 272 | the graph, cols 3–12, with one scale line (below) |
| 464–512 | 48 | under the graph: its beginning at the left (or the refresh rates), its name in the middle, "Now" at the right |
| to 688 | | Charging and Discharging: five values, headings on baseline 600, values on 688. Statistics: a table, headings on 576, lines on 632 and 688 |

**Scale:** every graph has one thin TICK line at a round value (the biggest of 1, 2, 5, 10, 20, 50 … up to 70 % of the graph's
height). It turns ASPHALT where the graph covers it, as the energy bar's ticks. Its number is size 32, HAZE, and ends col 2: never
in the graph, which would run through it. No unit: the big number at the top has it.

**A graph you can tap** has "›" after its name: on Statistics it shows the other graph, on Charging the AC current's buttons in the
graph's place, and "Show the graph ›" goes back. The five values stay.

With no cable in, Charging shows its settings instead of the graph and values: buttons at y 320–432 and 576–688, level with the
third page name and Close, their headings 16 above. Discharging keeps the five values and explains itself in the graph's place.

![Statistics](std_statistics.png)
![Live charge](std_live_charge.png)
![Discharging](std_discharging.png)

**Service panel:** the log in cols 1–7, the rows in cols 8–12 (names in col 8, values from col 9), buttons one column each
(y 472–536; Restart alone at y 624–688). The panel is y 32–440, the log 20 lines, 32 px each.

![Service panel](std_panel.png)

## 12. Not settled yet

- BLUE at size 80 in bright sun: to be looked at in the car. `#5A8FF0` (contrast 5.3) is the lighter alternative.
- Blue table figures on Statistics are size 56, the smallest blue there is: same check.
- That the car really dims this screen at night: to be checked in the car.

## 13. Checklist for a new or changed screen

1. Draw a mockup first, with the grid over it: `sh design/gridov.sh in.png out.png "<y lines>"`.
2. Is everything on a column edge, inside the frame, and on the 8 px unit?
3. Does each height, corner, size and colour come from the tables above, for the same role?
4. Do the widest values fit, and does anything move when they change?
5. What does it show when the value is unknown, or the dongle is missing?
6. Does every tap target answer, and is its area at least 96 px high (or shared with its neighbours)?
