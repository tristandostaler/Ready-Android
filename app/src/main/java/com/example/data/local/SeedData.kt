package com.example.data.local

import com.example.data.model.ChecklistCategory
import com.example.data.model.ChecklistItemEntity
import com.example.data.model.ChecklistPriority
import com.example.data.model.EmergencyChecklistEntity
import com.example.data.model.GuideCategory
import com.example.data.model.GuidePriority
import com.example.data.model.InventoryCategory
import com.example.data.model.InventoryItemEntity
import com.example.data.model.SurvivalGuideEntity
import java.util.concurrent.TimeUnit

object SeedData {

    private fun daysFromNow(days: Long): Long =
        System.currentTimeMillis() + TimeUnit.DAYS.toMillis(days)

    fun initialGuides(): List<SurvivalGuideEntity> = listOf(
        SurvivalGuideEntity(
            id = "water_purification",
            title = "Water Procurement & Purification",
            subtitle = "Boiling, chemical disinfection, solar SODIS, and improvised filtration",
            category = GuideCategory.WATER.name,
            priority = GuidePriority.CRITICAL.name,
            readMinutes = 6,
            bannerKey = "water_shelter",
            keyRulesEncoded = listOf(
                "Plan 1 gallon (4 liters) per person per day minimum for drinking and basic hygiene.",
                "Always pre-filter cloudy or silty water through cloth before boiling or chemical treatment.",
                "Never drink seawater, urine, or water with chemical sheen or dead animals nearby."
            ).joinToString("\n---\n"),
            stepsEncoded = listOf(
                "1. Pre-Filter Sediment||Pour turbid water through a clean bandana, coffee filter, or layered sand-and-charcoal cone to remove suspended particles that shield pathogens from treatment.",
                "2. Rolling Boil (Gold Standard)||Bring clear water to a full rolling boil for 1 full minute. Above 6,500 ft (2,000 m) elevation, boil for 3 full minutes. Let cool covered; pour back and forth to re-aerate flat taste.",
                "3. Unscented Bleach Disinfection||Use plain 6%–8.25% sodium hypochlorite household bleach with no scents or color-safe additives. Mix thoroughly and wait 30 minutes (60 minutes if water is cold or cloudy). A faint chlorine odor confirms active dosing.",
                "4. Hollow-Fiber & Ceramic Filters||Backflush hollow-fiber filters (e.g., 0.1 micron) after turbid batches and protect wet filter cartridges from freezing temperatures, which fracture internal membranes.",
                "5. Solar Disinfection (SODIS)||Fill clear PET plastic bottles with clear pre-filtered water and lay horizontally in direct sunlight for 6 hours (or 2 consecutive days under heavy cloud cover)."
            ).joinToString("\n===\n"),
            quickRefEncoded = listOf(
                "6% Bleach per 1 Liter (Clear)||2 drops (wait 30 min)",
                "6% Bleach per 1 Gallon (Clear)||8 drops (wait 30 min)",
                "Cloudy Water Bleach Dose||Double drops, wait 60 min",
                "Boiling Altitude Threshold||3 min above 6,500 ft"
            ).joinToString("\n===\n"),
            isBookmarked = true,
            isReviewed = true
        ),
        SurvivalGuideEntity(
            id = "emergency_shelter",
            title = "Emergency Shelter & Insulation",
            subtitle = "Site selection, tarp A-frames, debris huts, and ground heat loss prevention",
            category = GuideCategory.SHELTER.name,
            priority = GuidePriority.CRITICAL.name,
            readMinutes = 5,
            bannerKey = "water_shelter",
            keyRulesEncoded = listOf(
                "Exposure kills in 3 hours in severe cold or wind—build shelter before dark and before exhaustion.",
                "Conduction into bare ground drains body heat 25x faster than air; ground insulation is mandatory.",
                "Avoid dry riverbeds (flash floods), valley floors (cold air sinks), and standing dead timber (widowmakers)."
            ).joinToString("\n---\n"),
            stepsEncoded = listOf(
                "1. Inspect Overhead & Drainage||Look straight up for dead branches ('widowmakers') and examine the terrain slope so rainwater drains away from your sleeping pad.",
                "2. Build a 6-Inch Insulation Bed||Pile dry pine needles, dead leaves, ferns, or flattened cardboard at least 6 inches compressed beneath your body. Use an emergency mylar blanket reflective-side up underneath or above you.",
                "3. Pitch a Low-Profile Tarp A-Frame||Run a taut ridgeline between two sturdy trees at waist height using a bowline and taut-line hitch. Stake corners tightly at 45 degrees with the low rear wall facing prevailing wind.",
                "4. Construct a Debris Hut (No Tarp)||Prop a stout 9–10 ft ridgepole onto a waist-high stump or forked tree, rib both sides with sticks at 45°, and heap 2–3 feet of dry leaves and brush across the exterior.",
                "5. Seal Drafts & Leave a Small Vent||Keep the interior volume tight so your body heat warms the trapped air, while leaving a fist-sized vent if burning a candle or stove to avoid carbon monoxide buildup."
            ).joinToString("\n===\n"),
            quickRefEncoded = listOf(
                "Rule of Threes (Exposure)||3 hours in harsh weather",
                "Minimum Ground Bedding||6 in (15 cm) compressed",
                "Debris Roof Thickness||24–36 in for rain/cold",
                "Campfire Distance from Tarp||Minimum 8–10 ft"
            ).joinToString("\n===\n"),
            isBookmarked = true,
            isReviewed = false
        ),
        SurvivalGuideEntity(
            id = "wilderness_trauma",
            title = "Wilderness Trauma & MARCH Protocol",
            subtitle = "Massive hemorrhage control, airway checks, wound care, and shock management",
            category = GuideCategory.MEDICAL.name,
            priority = GuidePriority.CRITICAL.name,
            readMinutes = 7,
            bannerKey = "medical_fire",
            keyRulesEncoded = listOf(
                "Follow MARCH strictly: Massive bleeding, Airway, Respiration, Circulation, Hypothermia.",
                "Uncontrolled arterial bleeding can be fatal in under 3 minutes—stop major bleeds first.",
                "Write the exact tourniquet application time clearly on the strap or patient's forehead."
            ).joinToString("\n---\n"),
            stepsEncoded = listOf(
                "1. M — Massive Hemorrhage||Apply firm direct pressure with sterile gauze. For life-threatening limb bleeding that soaks through dressings, apply a commercial windlass tourniquet 2–3 inches above the wound (never over a joint) and tighten until bleeding completely stops.",
                "2. A — Airway||Confirm the casualty can speak clearly. If unresponsive, use a head-tilt/chin-lift (or jaw-thrust if spinal trauma is suspected) and clear visible obstructions. Place in recovery position if breathing.",
                "3. R — Respiration||Expose and inspect the chest front and back for sucking chest wounds or uneven rise. Seal penetrating chest wounds immediately with a vented chest seal or occlusive plastic taped on three sides.",
                "4. C — Circulation & Wound Irrigation||Treat non-massive wounds by irrigating thoroughly with clean potable water using high volume. Pack deep junctional wounds tightly with hemostatic or compressed gauze and hold steady pressure for 3+ minutes.",
                "5. H — Hypothermia & Shock Prevention||Trauma victims lose clotting efficiency rapidly when chilled. Strip wet clothing, insulate from the ground, wrap in an emergency thermal blanket, and monitor pulse and alertness every 15 minutes."
            ).joinToString("\n===\n"),
            quickRefEncoded = listOf(
                "Tourniquet Placement||2–3 in above wound, never on joint",
                "Direct Pressure Hold||3–5 min continuous without peeking",
                "Normal Adult Pulse||60–100 beats / min",
                "Wound Flush Solution||Clean potable drinking water"
            ).joinToString("\n===\n"),
            isBookmarked = true,
            isReviewed = false
        ),
        SurvivalGuideEntity(
            id = "wet_weather_firecraft",
            title = "Firecraft in Wet & Windy Conditions",
            subtitle = "Fatwood harvesting, feather sticks, ferro rod technique, and platform fires",
            category = GuideCategory.FIRE.name,
            priority = GuidePriority.ESSENTIAL.name,
            readMinutes = 5,
            bannerKey = "medical_fire",
            keyRulesEncoded = listOf(
                "Prepare 3x more tinder, pencil-lead kindling, and thumb-thick fuel than you think you need BEFORE striking a spark.",
                "Wet wood is almost always bone dry inside—split dead standing limbs to reach the dry heartwood.",
                "Build a dry stick platform when ground is snow-covered or waterlogged."
            ).joinToString("\n---\n"),
            stepsEncoded = listOf(
                "1. Build a Dry Base & Windbreak||Lay a flat raft of wrist-thick green or damp logs directly on wet soil or snow so your initial ember never touches moisture. Position logs or rocks upwind to deflect gusts.",
                "2. Harvest Dry Inner Tinder||Strip papery outer birch bark, dry cedar inner bark, or split resin-rich pine stumps ('fatwood'). Scrape fine fluff using the 90-degree spine of your knife.",
                "3. Carve Feather Sticks||Split a forearm-length dry dead branch into quarters and shave thin, curled ribbons along the sharp dry edge without detaching them. Make 4–6 dense feather sticks.",
                "4. Ferro Rod Pull Technique||Anchor the ferro rod tip firmly against your tinder bundle and pull the rod backward against a stationary striker spine. Pulling avoids knocking your tinder nest apart.",
                "5. Feed Oxygen, Not Smothering Logs||Transfer flame onto matchstick kindling laid in a loose teepee or log-cabin shape. Only add wrist-thick wood once a glowing bed of orange coals is established."
            ).joinToString("\n===\n"),
            quickRefEncoded = listOf(
                "Tinder Size||Hair-thin curls, cotton, birch bark",
                "Kindling Stage 1||Matchstick to pencil thickness",
                "Kindling Stage 2||Finger to thumb thickness",
                "Cold-Out Check||Douse, stir ashes, feel with back of hand"
            ).joinToString("\n===\n"),
            isBookmarked = false,
            isReviewed = false
        ),
        SurvivalGuideEntity(
            id = "grid_down_comms",
            title = "Grid-Down Radio & Power Rationing",
            subtitle = "NOAA weather bands, FRS/GMRS emergency channels, 3-3-3 protocol, and battery care",
            category = GuideCategory.COMMS.name,
            priority = GuidePriority.ESSENTIAL.name,
            readMinutes = 6,
            bannerKey = "comms_evac",
            keyRulesEncoded = listOf(
                "Cell towers typically lose backup power within 8–24 hours of a regional grid failure.",
                "Agree on a radio channel and scheduled check-in windows with family BEFORE emergencies occur.",
                "Keep lithium battery banks between 20%–80% during long storage and warm inside your jacket in freezing weather."
            ).joinToString("\n---\n"),
            stepsEncoded = listOf(
                "1. Monitor NOAA Weather Radio||Scan the 7 NOAA VHF frequencies (162.400–162.550 MHz) for official emergency alerts, shelter locations, and boil-water notices. Use hand-crank or AA-powered receivers.",
                "2. Apply the 3-3-3 Radio Schedule||To conserve handheld radio batteries, power on every 3 hours (e.g., 12:00, 3:00, 6:00, 9:00), listen and transmit for 3 minutes on Channel 3 (FRS/GMRS 462.6125 MHz), then switch off.",
                "3. Maximize Line-of-Sight Range||VHF/UHF handheld signals are blocked by hills and concrete. Move to the highest safe elevation, step outside buildings, and hold the antenna strictly vertical.",
                "4. Triage Phone & Power Bank Usage||Switch smartphones to Airplane Mode immediately to stop battery drain from searching dead towers. Lower screen brightness to minimum and reserve power for offline maps and check-ins.",
                "5. Solar Panel Positioning||Angle portable folding solar panels perpendicular to the sun, avoid partial shading across cells, and charge an intermediate power bank rather than plugging phones directly in unstable sun."
            ).joinToString("\n===\n"),
            quickRefEncoded = listOf(
                "NOAA VHF Band||162.400 – 162.550 MHz",
                "FRS/GMRS Wilderness Ch.||Channel 3 (462.6125 MHz)",
                "GMRS Emergency / Travel||Channel 20 (462.6750 MHz)",
                "3-3-3 Check-In Plan||Every 3 hrs, 3 min, Ch. 3"
            ).joinToString("\n===\n"),
            isBookmarked = false,
            isReviewed = false
        ),
        SurvivalGuideEntity(
            id = "shelter_in_place_72h",
            title = "Home Shelter-in-Place & Utility Shutoffs",
            subtitle = "Gas, water, and electrical isolation, room sealing, and indoor safety",
            category = GuideCategory.SHELTER.name,
            priority = GuidePriority.CRITICAL.name,
            readMinutes = 5,
            bannerKey = "water_shelter",
            keyRulesEncoded = listOf(
                "NEVER operate portable generators, charcoal grills, or camp stoves indoors or in attached garages—carbon monoxide is odorless and lethal.",
                "Only shut off main natural gas if you smell rotten eggs, hear hissing, or see structural damage; utility technicians must restore gas safely.",
                "Fill bathtubs and clean containers immediately upon storm warnings before municipal pressure drops."
            ).joinToString("\n---\n"),
            stepsEncoded = listOf(
                "1. Capture Emergency Water Immediately||Sanitize and fill bathtub bladders, pitchers, and pots before pumps fail. Remember your home water heater tank holds 30–50 gallons of potable reserve water after shutting off its intake valve and power/gas.",
                "2. Know Main Shutoff Valves||Tag your main water valve, electrical breaker panel, and exterior gas meter valve with reflective tape. Keep a dedicated non-sparking gas shutoff wrench tethered near the meter.",
                "3. Preserve Cold Food||Keep refrigerator doors closed (safe ~4 hours) and full freezers closed (safe ~48 hours). Eat perishable fridge items first, freezer goods second, and shelf-stable pantry goods last.",
                "4. Create a Thermal Core Room||During winter blackouts, move everyone into one small interior south-facing room. Hang blankets over windows and doors, pitch an indoor tent over mattresses, and layer dry wool/synthetic clothing.",
                "5. Seal Against Smoke or Fallout||If authorities warn of hazardous smoke or airborne particulates, shut off HVAC systems, close fireplace dampers, and tape plastic sheeting tightly over window frames and door gaps."
            ).joinToString("\n===\n"),
            quickRefEncoded = listOf(
                "Closed Fridge Safe Time||~4 hours",
                "Full Closed Freezer||~48 hours (24h half-full)",
                "Generator Safe Distance||20+ ft downwind from windows",
                "Water Heater Reserve||30–50 gallons (shut intake first)"
            ).joinToString("\n===\n"),
            isBookmarked = false,
            isReviewed = false
        ),
        SurvivalGuideEntity(
            id = "evacuation_protocol",
            title = "Wildfire & Storm Evacuation Protocol",
            subtitle = "Go-now triggers, 15-minute load order, vehicle readiness, and rally points",
            category = GuideCategory.EVACUATION.name,
            priority = GuidePriority.CRITICAL.name,
            readMinutes = 5,
            bannerKey = "comms_evac",
            keyRulesEncoded = listOf(
                "Leave early when Level 2 ('Set') warnings issue—waiting for Level 3 ('Go') risks gridlocked roads.",
                "Maintain at least a half-tank of vehicle fuel year-round; gas pumps fail without electricity.",
                "Establish two family rally points: one local neighborhood landmark and one out-of-region contact."
            ).joinToString("\n---\n"),
            stepsEncoded = listOf(
                "1. Follow the 5 P's Load Order||Prioritize: People & Pets, Prescriptions & Eyeglasses, Papers (IDs, insurance, deeds, cash), Personal electronics & chargers, and Priceless irreplaceables.",
                "2. Stage Vehicle Facing Outward||Back your car into the driveway with windows rolled up and keys on your person. Keep garage door manual release cords accessible in case power drops.",
                "3. Plan 3 Redundant Routes||Map at least three distinct exit directions on a physical paper road atlas—never rely solely on cellular navigation during mass evacuations.",
                "4. Dress for Smoke & Debris||Wear cotton or wool long sleeves, heavy denim pants, sturdy leather boots, work gloves, and N95 respirators. Avoid synthetic polyester that melts under radiant heat.",
                "5. Leave a Clear Status Note||Before locking up, write evacuation destination, departure time, and headcount on a visible note taped inside a front window for first responders or arriving family."
            ).joinToString("\n===\n"),
            quickRefEncoded = listOf(
                "Minimum Fuel Rule||Never drop below 1/2 tank",
                "Air Filtration Mask||N95 / P100 for wildfire smoke",
                "Flood Water Rule||6 in knocks adult; 12 in floats car",
                "Cash Reserve||Small bills ($1, $5, $10, $20)"
            ).joinToString("\n===\n"),
            isBookmarked = false,
            isReviewed = false
        ),
        SurvivalGuideEntity(
            id = "food_storage_rotation",
            title = "Long-Term Food Storage & Calorie Planning",
            subtitle = "FIFO pantry rotation, Mylar sealing, oxygen absorbers, and rationing",
            category = GuideCategory.FOOD.name,
            priority = GuidePriority.ESSENTIAL.name,
            readMinutes = 5,
            bannerKey = "water_shelter",
            keyRulesEncoded = listOf(
                "Store what you eat, and eat what you store—sudden diet changes cause gastrointestinal distress in emergencies.",
                "Four enemies destroy stored food: Heat, Light, Moisture, and Oxygen.",
                "Budget 2,000–2,400 kcal per adult per day (up to 3,000 kcal during heavy physical labor or cold weather)."
            ).joinToString("\n---\n"),
            stepsEncoded = listOf(
                "1. Enforce First-In, First-Out (FIFO)||Place newly purchased cans and dry goods behind older stock. Write purchase and expiration month/year in bold permanent marker on lids.",
                "2. Protect Dry Staples in Mylar||White rice, rolled oats, dried beans, pasta, and wheat berries last 15–25 years when sealed in 7-mil Mylar bags with appropriately sized oxygen absorbers inside food-grade buckets.",
                "3. Keep Storage Cool & Dark||Every 18°F (10°C) increase in storage temperature cuts food shelf life roughly in half. Target 50°F–70°F (10°C–21°C) away from water heaters and exterior garage walls.",
                "4. Balance Macronutrients & Comfort||Pair high-calorie carbs with shelf-stable fats (olive oil, peanut butter, canned fish) and electrolytes. Include spices, coffee, tea, and chocolate to preserve morale.",
                "5. Inspect Before Eating||Discard any metal cans that are bulging, leaking, deeply dented along a seam, or spurt foam upon opening—botulism toxin has no odor or taste."
            ).joinToString("\n===\n"),
            quickRefEncoded = listOf(
                "Daily Adult Calorie Target||2,000 – 2,400 kcal",
                "White Rice (Sealed Mylar)||20–25 years",
                "Canned Meats & Vegetables||2–5 years (cool storage)",
                "O2 Absorber per 1-Gal Bag||300–500 cc"
            ).joinToString("\n===\n"),
            isBookmarked = false,
            isReviewed = false
        ),
        SurvivalGuideEntity(
            id = "land_navigation",
            title = "Land Navigation Without GPS",
            subtitle = "Compass bearings, topographic contour lines, and sun-based direction finding",
            category = GuideCategory.NAVIGATION.name,
            priority = GuidePriority.FIELD_SKILL.name,
            readMinutes = 6,
            bannerKey = "comms_evac",
            keyRulesEncoded = listOf(
                "Tightly spaced contour lines indicate steep cliffs; widely spaced lines indicate gentle slopes.",
                "Contour 'V' shapes point UPSTREAM toward higher ground when crossing valleys and creeks.",
                "Always orient your paper map to north before walking a bearing."
            ).joinToString("\n---\n"),
            stepsEncoded = listOf(
                "1. Orient Map with Baseplate Compass||Rotate the compass bezel to 0° (North), align the compass edge parallel to the map's north-south grid lines, and turn your body until the red magnetic needle sits inside the orienting arrow ('Red in the Shed').",
                "2. Account for Magnetic Declination||Check the declination diagram at the bottom of your topographic map. Adjust bearings between True North and Magnetic North—errors of 15° put you over 400 meters off-course per mile.",
                "3. Use Handrails & Catching Features||Follow obvious linear landmarks like ridgelines, creeks, or trails ('handrails'), and identify a large unmistakable boundary beyond your target ('catching feature') so you know if you overshoot.",
                "4. Shadow-Stick Method (No Compass)||Plant a vertical 3-foot stick in flat sunlit ground and mark the shadow tip with a rock (West). Wait 20–30 minutes and mark the new shadow tip (East). Draw a line connecting them; perpendicular points North-South.",
                "5. Estimate Distance by Pace Count||Count every time your left foot strikes on flat ground over 100 meters (typically 60–70 double-paces). Track every 100m using ranger beads or pebbles in your pocket."
            ).joinToString("\n===\n"),
            quickRefEncoded = listOf(
                "Contour 'V' Shape||Points uphill / upstream",
                "Shadow-Stick First Mark||Always points West",
                "Northern Star (Polaris)||End of Little Dipper handle",
                "Avg. Walking Speed||3 mph flat / 1.5 mph steep"
            ).joinToString("\n===\n"),
            isBookmarked = false,
            isReviewed = false
        ),
        SurvivalGuideEntity(
            id = "signaling_rescue",
            title = "Emergency Signaling & Rescue Codes",
            subtitle = "Rule of Three signals, mirror aiming, whistle blasts, and ground-to-air symbols",
            category = GuideCategory.COMMS.name,
            priority = GuidePriority.FIELD_SKILL.name,
            readMinutes = 4,
            bannerKey = "comms_evac",
            keyRulesEncoded = listOf(
                "Anything repeated in sets of THREE is the universal international distress signal.",
                "A quality signal mirror can be spotted by aircraft over 10 miles away in clear sunlight.",
                "Stay put once lost unless staying puts you in immediate danger—moving makes search tracking far harder."
            ).joinToString("\n---\n"),
            stepsEncoded = listOf(
                "1. Pealess Whistle Blasts||Sound 3 sharp, loud whistle blasts, pause 60 seconds, and listen carefully for a 2-blast responder reply. A whistle carries 3x farther than shouting and preserves energy.",
                "2. Aim a Signal Mirror Accurately||Hold the mirror near your cheek, extend your other hand in a 'V' framing the distant aircraft or ridge, and tilt the mirror so the reflected sunlight spot sweeps squarely across your 'V' fingers.",
                "3. Build High-Contrast Ground Signals||In an open clearing, build large letters at least 10 ft tall using rocks, dark logs on snow, or bright tarps: 'V' = Require Assistance, 'X' = Require Medical Help, '->' = Direction Traveling.",
                "4. Smoke & Night Light Signals||Keep green leafy branches or rubber ready to throw onto a hot fire for thick daytime smoke contrast. At night, flash 3 strobe bursts or build three evenly spaced signal fires in a triangle."
            ).joinToString("\n===\n"),
            quickRefEncoded = listOf(
                "Universal Distress||3 blasts / 3 flashes / 3 fires",
                "Ground Symbol 'V'||Require assistance",
                "Ground Symbol 'X'||Require medical aid",
                "Morse SOS||• • •  — — —  • • •"
            ).joinToString("\n===\n"),
            isBookmarked = false,
            isReviewed = false
        ),
        SurvivalGuideEntity(
            id = "sanitation_hygiene",
            title = "Off-Grid Sanitation & Disease Control",
            subtitle = "Twin-bucket toilet system, wilderness cat-holes, and disinfecting solutions",
            category = GuideCategory.SANITATION.name,
            priority = GuidePriority.ESSENTIAL.name,
            readMinutes = 4,
            bannerKey = "water_shelter",
            keyRulesEncoded = listOf(
                "More disaster casualties stem from preventable diarrheal illness than direct trauma—hand hygiene is non-negotiable.",
                "Never flush toilets if municipal sewer lines are broken or backed up.",
                "Always separate liquid and solid waste in bucket toilets to eliminate odor and fly attraction."
            ).joinToString("\n---\n"),
            stepsEncoded = listOf(
                "1. Set Up a Twin-Bucket Toilet||Label two 5-gallon buckets: one for urine, one lined with double heavy contractor bags for solids. Cover each solid use with a scoop of sawdust, peat moss, cat litter, or lime and snap a tight gamma lid shut.",
                "2. Dig Proper Wilderness Cat-Holes||Locate cat-holes at least 200 feet (70 adult paces) downhill from any stream, well, camp, or trail. Dig 6–8 inches deep into active organic topsoil, bury completely, and mark with a vertical stick.",
                "3. Enforce Strict Handwashing||Set up a gravity tippy-tap or dedicated soap-and-water station outside the sanitation area. Wash hands vigorously for 20 seconds after waste handling and before every meal prep.",
                "4. Mix Surface Disinfectant||Sanitize food prep surfaces and buckets using a 1:10 diluted unscented bleach solution (roughly 1.5 cups bleach per gallon of water). Never mix bleach with ammonia or vinegar."
            ).joinToString("\n===\n"),
            quickRefEncoded = listOf(
                "Cat-Hole Water Distance||200 ft (70 paces) minimum",
                "Cat-Hole Depth||6–8 inches in topsoil",
                "Surface Disinfectant||1 part bleach : 10 parts water",
                "Chemical Hazard||NEVER mix bleach + ammonia"
            ).joinToString("\n===\n"),
            isBookmarked = false,
            isReviewed = false
        ),
        SurvivalGuideEntity(
            id = "cold_weather_survival",
            title = "Cold Weather & Hypothermia Response",
            subtitle = "Layering discipline, recognizing hypothermia stages, and safe rewarming",
            category = GuideCategory.MEDICAL.name,
            priority = GuidePriority.CRITICAL.name,
            readMinutes = 5,
            bannerKey = "medical_fire",
            keyRulesEncoded = listOf(
                "Cotton kills in cold weather—it traps sweat and loses 90% of insulating ability when wet. Wear wool or synthetic base layers.",
                "Vent layers BEFORE you start sweating ('Be bold, start cold').",
                "Handle severe hypothermia victims gently—rough movement or rubbing limbs can trigger cardiac arrest."
            ).joinToString("\n---\n"),
            stepsEncoded = listOf(
                "1. Apply the 3-Layer System||Base layer (merino wool or polyester) wicks moisture; mid-layer (fleece or down) traps warm dead air; outer shell blocks wind and precipitation without sealing sweat inside.",
                "2. Spot the 'Umbles' Early||Early hypothermia presents as Mumbling, Fumbling, Stumbling, and Grumbling alongside uncontrollable shivering. Stop immediately when these appear—do not push on.",
                "3. Halt Heat Loss & Rewarm Core||Move out of wind, strip wet clothing, put victim into a dry sleeping bag insulated from ground, and apply warm water bottles wrapped in cloth to armpits, neck, and groin (core first, not extremities).",
                "4. Hydrate & Feed Simple Sugars||If the casualty is fully alert and can swallow safely, give warm sweet liquids (electrolyte mix, hot cocoa, sugar water). Never give alcohol or caffeine.",
                "5. Frostbite Field Rules||Never rub frostbitten skin with snow or hands. Only rewarm frozen digits in 98°F–102°F water if there is ZERO chance of refreezing—refreezing thawed tissue causes catastrophic damage."
            ).joinToString("\n===\n"),
            quickRefEncoded = listOf(
                "Early Warning Signs||Mumbles, Fumbles, Stumbles",
                "Severe Sign||Shivering STOPS + confusion",
                "Core Heat Zones||Neck, armpits, groin",
                "Frostbite Water Temp||98°F–102°F (warm, not hot)"
            ).joinToString("\n===\n"),
            isBookmarked = false,
            isReviewed = false
        )
    )

    fun initialInventory(): List<InventoryItemEntity> = listOf(
        InventoryItemEntity(
            name = "Potable Water Jugs (5-Gal)",
            category = InventoryCategory.WATER.name,
            quantity = 4,
            targetQuantity = 6,
            unit = "jugs",
            location = "Garage Rack A",
            expirationMillis = daysFromNow(120),
            notes = "Rotate every 6 months; treated with unscented bleach"
        ),
        InventoryItemEntity(
            name = "Sawyer Squeeze Water Filter",
            category = InventoryCategory.WATER.name,
            quantity = 2,
            targetQuantity = 2,
            unit = "units",
            location = "Bug-Out Bag",
            expirationMillis = null,
            notes = "0.1 micron hollow fiber; include backflush syringe"
        ),
        InventoryItemEntity(
            name = "Freeze-Dried Meal Pouches",
            category = InventoryCategory.FOOD.name,
            quantity = 18,
            targetQuantity = 24,
            unit = "pouches",
            location = "Pantry Shelf B",
            expirationMillis = daysFromNow(365 * 8L),
            notes = "Assorted entrees, ~650 kcal each"
        ),
        InventoryItemEntity(
            name = "Canned Black Beans & Chili",
            category = InventoryCategory.FOOD.name,
            quantity = 14,
            targetQuantity = 16,
            unit = "cans",
            location = "Pantry Shelf A",
            expirationMillis = daysFromNow(28),
            notes = "FIFO rotation due soon—pull forward for dinner use"
        ),
        InventoryItemEntity(
            name = "Emergency Calorie Bars (3600 kcal)",
            category = InventoryCategory.FOOD.name,
            quantity = 3,
            targetQuantity = 4,
            unit = "packs",
            location = "Vehicle Kit",
            expirationMillis = daysFromNow(-6),
            notes = "Past printed date—replace on next supply run"
        ),
        InventoryItemEntity(
            name = "CAT Gen-7 Tourniquets",
            category = InventoryCategory.MEDICAL.name,
            quantity = 2,
            targetQuantity = 2,
            unit = "units",
            location = "IFAK Trauma Pouch",
            expirationMillis = null,
            notes = "Pre-staged out of plastic wrapper, time strap open"
        ),
        InventoryItemEntity(
            name = "Electrolyte Oral Rehydration Packs",
            category = InventoryCategory.MEDICAL.name,
            quantity = 12,
            targetQuantity = 20,
            unit = "packs",
            location = "Hall Medical Tote",
            expirationMillis = daysFromNow(19),
            notes = "Critical for heat illness or GI dehydration"
        ),
        InventoryItemEntity(
            name = "20,000 mAh Solar Power Bank",
            category = InventoryCategory.POWER.name,
            quantity = 2,
            targetQuantity = 2,
            unit = "units",
            location = "Charging Station",
            expirationMillis = null,
            notes = "Top off charge on the 1st of every quarter"
        ),
        InventoryItemEntity(
            name = "AA Lithium Batteries",
            category = InventoryCategory.POWER.name,
            quantity = 16,
            targetQuantity = 24,
            unit = "cells",
            location = "Utility Drawer",
            expirationMillis = daysFromNow(365 * 5L),
            notes = "Cold-weather rated for headlamps & NOAA radio"
        ),
        InventoryItemEntity(
            name = "Hand-Crank NOAA / AM-FM Radio",
            category = InventoryCategory.COMMS.name,
            quantity = 1,
            targetQuantity = 1,
            unit = "unit",
            location = "Bug-Out Bag",
            expirationMillis = null,
            notes = "Tested quarterly; includes built-in LED flashlight"
        ),
        InventoryItemEntity(
            name = "10x10 Ripstop Tarp & 550 Paracord",
            category = InventoryCategory.SHELTER.name,
            quantity = 1,
            targetQuantity = 1,
            unit = "kit",
            location = "Bug-Out Bag",
            expirationMillis = null,
            notes = "100 ft paracord + 6 aluminum stakes"
        ),
        InventoryItemEntity(
            name = "Heavy-Duty Contractor Trash Bags",
            category = InventoryCategory.SANITATION.name,
            quantity = 2,
            targetQuantity = 2,
            unit = "boxes",
            location = "Garage Tote C",
            expirationMillis = null,
            notes = "3-mil thickness for twin-bucket toilet & rain gear"
        )
    )

    data class SeedChecklistBundle(
        val checklist: EmergencyChecklistEntity,
        val items: List<ChecklistItemEntity>
    )

    fun initialChecklists(): List<SeedChecklistBundle> = listOf(
        SeedChecklistBundle(
            checklist = EmergencyChecklistEntity(
                title = "72-Hour Bug-Out Bag",
                description = "Grab-and-go pack for rapid evacuation on foot or by vehicle.",
                category = ChecklistCategory.BUG_OUT.name,
                isBuiltIn = true
            ),
            items = listOf(
                ChecklistItemEntity(0, 0, "Water (3L capacity) + Hollow-Fiber Filter", "Sawyer Squeeze or Katadyn + 2 collapsible pouches", ChecklistPriority.CRITICAL.name, true),
                ChecklistItemEntity(0, 0, "Water Purification Tablets (Backup)", "Chlorine dioxide tablets for viral protection", ChecklistPriority.CRITICAL.name, true),
                ChecklistItemEntity(0, 0, "72-Hour No-Cook Rations (6,000+ kcal)", "High-calorie bars, nut butter, jerky, trail mix", ChecklistPriority.CRITICAL.name, true),
                ChecklistItemEntity(0, 0, "Compact Tarp / Bivy + Mylar Thermal Blanket", "Include 50 ft of 550 paracord and 4 stakes", ChecklistPriority.CRITICAL.name, true),
                ChecklistItemEntity(0, 0, "3 Fire Ignition Methods", "BIC lighter, stormproof matches, ferro rod + tinder", ChecklistPriority.CRITICAL.name, true),
                ChecklistItemEntity(0, 0, "IFAK First Aid & Personal Prescriptions", "7-day supply of critical meds + trauma dressing", ChecklistPriority.CRITICAL.name, false),
                ChecklistItemEntity(0, 0, "Headlamp + Spare Lithium Batteries", "Red-light mode preserves night vision", ChecklistPriority.CRITICAL.name, true),
                ChecklistItemEntity(0, 0, "Fixed-Blade Knife & Multi-Tool", "Full-tang stainless or carbon steel blade", ChecklistPriority.RECOMMENDED.name, true),
                ChecklistItemEntity(0, 0, "NOAA Crank Radio & FRS/GMRS Pair", "Pre-programmed local repeater & family channel", ChecklistPriority.RECOMMENDED.name, false),
                ChecklistItemEntity(0, 0, "Physical Waterproof Maps & Baseplate Compass", "Local state highway atlas + topo quadrangle", ChecklistPriority.RECOMMENDED.name, false),
                ChecklistItemEntity(0, 0, "Copies of IDs, Insurance & Cash ($200 small bills)", "Sealed inside waterproof zip pouch", ChecklistPriority.CRITICAL.name, false),
                ChecklistItemEntity(0, 0, "Wool Socks, Rain Poncho & Work Gloves", "Change of dry socks prevents trench foot", ChecklistPriority.RECOMMENDED.name, true),
                ChecklistItemEntity(0, 0, "N95 Respirators & Safety Goggles", "Smoke, ash, and structural dust protection", ChecklistPriority.RECOMMENDED.name, false),
                ChecklistItemEntity(0, 0, "Pealess Whistle & Signal Mirror", "Clip whistle to pack sternum strap", ChecklistPriority.OPTIONAL.name, true)
            )
        ),
        SeedChecklistBundle(
            checklist = EmergencyChecklistEntity(
                title = "Home Shelter-in-Place (14-Day)",
                description = "Essential provisions to stay self-reliant indoors during grid or supply disruptions.",
                category = ChecklistCategory.SHELTER.name,
                isBuiltIn = true
            ),
            items = listOf(
                ChecklistItemEntity(0, 0, "14-Day Drinking Water Reserve", "1 gallon per person per day minimum", ChecklistPriority.CRITICAL.name, false),
                ChecklistItemEntity(0, 0, "14-Day Shelf-Stable Food & Manual Can Opener", "Beans, rice, oats, canned proteins, oil, salt", ChecklistPriority.CRITICAL.name, true),
                ChecklistItemEntity(0, 0, "Utility Shutoff Wrench (Gas & Water)", "Stored on a hook right beside the meter", ChecklistPriority.CRITICAL.name, true),
                ChecklistItemEntity(0, 0, "Carbon Monoxide & Smoke Detectors (Battery)", "Test alarms monthly; spare 9V/AA cells", ChecklistPriority.CRITICAL.name, true),
                ChecklistItemEntity(0, 0, "Twin-Bucket Emergency Sanitation Kit", "Two 5-gal buckets, heavy bags, sawdust/kitty litter", ChecklistPriority.CRITICAL.name, true),
                ChecklistItemEntity(0, 0, "Outdoor Camp Stove & Extra Propane Canisters", "Operate strictly outdoors or open patio", ChecklistPriority.RECOMMENDED.name, false),
                ChecklistItemEntity(0, 0, "Plastic Sheeting & Duct Tape", "For sealing doors/windows against smoke or fallout", ChecklistPriority.RECOMMENDED.name, false),
                ChecklistItemEntity(0, 0, "ABC Dry Chemical Fire Extinguisher", "Verify pressure needle sits in green zone", ChecklistPriority.CRITICAL.name, true),
                ChecklistItemEntity(0, 0, "Unscented Household Bleach (6%–8.25%)", "Fresh bottle rotated every 6–12 months", ChecklistPriority.RECOMMENDED.name, true),
                ChecklistItemEntity(0, 0, "30-Day Supply of Prescription Medications", "Include fever reducers, antihistamines, electrolytes", ChecklistPriority.CRITICAL.name, false)
            )
        ),
        SeedChecklistBundle(
            checklist = EmergencyChecklistEntity(
                title = "Grid-Down Power Outage",
                description = "Immediate blackout checklist for lighting, power rationing, and food preservation.",
                category = ChecklistCategory.POWER.name,
                isBuiltIn = true
            ),
            items = listOf(
                ChecklistItemEntity(0, 0, "Unplug Sensitive Electronics & Appliances", "Protects against power restoration surges", ChecklistPriority.CRITICAL.name, false),
                ChecklistItemEntity(0, 0, "Stage LED Lanterns & Headlamps", "Avoid open-flame candles near curtains or bedding", ChecklistPriority.CRITICAL.name, true),
                ChecklistItemEntity(0, 0, "Charge Phones & Power Banks to 100%", "Switch non-essential phones to Airplane Mode", ChecklistPriority.CRITICAL.name, true),
                ChecklistItemEntity(0, 0, "Check Freezer & Fridge Thermometers", "Keep doors shut; consolidate ice packs on top shelf", ChecklistPriority.RECOMMENDED.name, false),
                ChecklistItemEntity(0, 0, "Tune NOAA Radio for Outage Restoration ETA", "Log utility outage report once safe", ChecklistPriority.RECOMMENDED.name, true),
                ChecklistItemEntity(0, 0, "Deploy Portable Solar Panel (Daylight)", "Position clear of roof shadows; feed battery bank", ChecklistPriority.OPTIONAL.name, false),
                ChecklistItemEntity(0, 0, "Verify Backup Heat & Ventilation Safety", "Confirm CO alarms active before any backup heater", ChecklistPriority.CRITICAL.name, false),
                ChecklistItemEntity(0, 0, "Check on Elderly or Medical-Device Neighbors", "Share spare power bank if oxygen/CPAP needed", ChecklistPriority.RECOMMENDED.name, false)
            )
        ),
        SeedChecklistBundle(
            checklist = EmergencyChecklistEntity(
                title = "Vehicle Get-Home & Winter Kit",
                description = "Trunk readiness kit for roadside breakdowns, blizzards, or stranded commutes.",
                category = ChecklistCategory.VEHICLE.name,
                isBuiltIn = true
            ),
            items = listOf(
                ChecklistItemEntity(0, 0, "Lithium Jump Starter & Heavy Jumper Cables", "Verify jump pack charge every 3 months", ChecklistPriority.CRITICAL.name, true),
                ChecklistItemEntity(0, 0, "Drinking Water & High-Calorie Rations", "Leave headspace in bottles so freezing won't burst", ChecklistPriority.CRITICAL.name, false),
                ChecklistItemEntity(0, 0, "Wool Blanket, Beanie & Insulated Gloves", "Essential if trapped overnight without engine heat", ChecklistPriority.CRITICAL.name, true),
                ChecklistItemEntity(0, 0, "Folding Shovel & Traction Boards / Sand", "Clear tailpipe snow to prevent CO poisoning", ChecklistPriority.RECOMMENDED.name, false),
                ChecklistItemEntity(0, 0, "LED Road Flares & High-Visibility Vest", "Place triangles 100 ft behind stalled vehicle", ChecklistPriority.CRITICAL.name, true),
                ChecklistItemEntity(0, 0, "Seatbelt Cutter & Window Breaker Tool", "Keep within driver's arm reach, not in trunk", ChecklistPriority.CRITICAL.name, true),
                ChecklistItemEntity(0, 0, "Tow Strap (20,000 lb rated) & Tire Inflator", "Inspect spare tire pressure seasonally", ChecklistPriority.RECOMMENDED.name, false),
                ChecklistItemEntity(0, 0, "Sturdy Walking Boots & Rain Shell", "For walking home if roads are impassable", ChecklistPriority.RECOMMENDED.name, false)
            )
        ),
        SeedChecklistBundle(
            checklist = EmergencyChecklistEntity(
                title = "Trauma & IFAK Medical Kit",
                description = "Individual First Aid Kit tailored for life-threatening bleeding and field emergencies.",
                category = ChecklistCategory.MEDICAL.name,
                isBuiltIn = true
            ),
            items = listOf(
                ChecklistItemEntity(0, 0, "CAT or SOF-T Commercial Tourniquet", "Avoid counterfeit straps; practice one-handed use", ChecklistPriority.CRITICAL.name, true),
                ChecklistItemEntity(0, 0, "Hemostatic Combat Gauze (Z-Fold)", "For deep junctional wounds where tourniquets don't fit", ChecklistPriority.CRITICAL.name, true),
                ChecklistItemEntity(0, 0, "4-Inch Israeli Emergency Pressure Bandage", "Multi-purpose compression dressing", ChecklistPriority.CRITICAL.name, true),
                ChecklistItemEntity(0, 0, "Twin-Pack Vented Chest Seals", "Covers both entry and exit thoracic wounds", ChecklistPriority.CRITICAL.name, false),
                ChecklistItemEntity(0, 0, "Heavy-Duty Trauma Shears", "Cut through denim, leather, and seatbelts fast", ChecklistPriority.RECOMMENDED.name, true),
                ChecklistItemEntity(0, 0, "Nitrile Exam Gloves (3+ Pairs, Non-Black)", "Light colors make blood visible in dim light", ChecklistPriority.CRITICAL.name, true),
                ChecklistItemEntity(0, 0, "Permanent Marker & Casualty Care Card", "Log tourniquet timestamp and vital signs", ChecklistPriority.RECOMMENDED.name, false),
                ChecklistItemEntity(0, 0, "SAM Moldable Splint & Elastic Wrap", "Immobilize sprains and extremity fractures", ChecklistPriority.OPTIONAL.name, false)
            )
        )
    )
}
