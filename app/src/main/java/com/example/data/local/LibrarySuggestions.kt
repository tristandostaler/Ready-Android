package com.example.data.local

// GENERATED from shtf-planner/shared/library-catalog.mjs — what the Library page suggests to download.
// Regenerate rather than editing by hand: scripts/gen-hub-content.mjs

object LibrarySuggestions {
    val CATEGORIES: List<String> = listOf("Medical", "Water & sanitation", "Food & garden", "Shelter & repair", "Power & radio", "Navigation & survival", "Preparedness", "Reference", "School & kids", "Stories & games", "Other")

    val ALL: List<LibrarySuggestion> = listOf(
        LibrarySuggestion("wikimed", "WikiMed Medical Encyclopedia", "All the medical articles of Wikipedia, with pictures: illnesses, drugs, anatomy.", "Medical", "⚕️", kiwix = "wikipedia_en_medicine", flavour = "maxi", mb = 1860),
        LibrarySuggestion("wikimed_mini", "WikiMed, short version", "Only the introduction of each medical article, without pictures. Fits on any phone.", "Medical", "⚕️", kiwix = "wikipedia_en_medicine", flavour = "mini", mb = 175),
        LibrarySuggestion("wikimed_fr", "WikiMed (français)", "Les articles médicaux de Wikipédia, avec images.", "Medical", "⚕️", kiwix = "wikipedia_fr_medicine", flavour = "maxi", mb = 860, lang = "fr"),
        LibrarySuggestion("field_medicine", "Field and emergency medicine", "A small collection of books for places without a doctor nearby.", "Medical", "🩹", kiwix = "zimgit-medicine_en", mb = 70),
        LibrarySuggestion("nhs_medicines", "NHS Medicines A to Z", "How common medicines work, how and when to take them, side effects. From the UK health service.", "Medical", "💊", kiwix = "nhs.uk_en_medicines", mb = 15),
        LibrarySuggestion("military_medicine", "Military medicine manuals", "Field manuals for medics and corpsmen. Written for trained people.", "Medical", "🎖️", kiwix = "irp.fas.org_en_military-medicine", mb = 65),
        LibrarySuggestion("water_library", "Water Treatment Library", "Seven documents on finding, treating and storing water.", "Water & sanitation", "💧", kiwix = "zimgit-water_en", mb = 21),
        LibrarySuggestion("food_water", "Food and water in an emergency", "FEMA and Red Cross booklet: storing, finding and treating water, storing food. PDF.", "Water & sanitation", "🥫", url = "https://www.fema.gov/pdf/library/f&web.pdf", mb = 1),
        LibrarySuggestion("epa_water", "Emergency disinfection of drinking water", "How to boil or bleach water, from the US Environmental Protection Agency. PDF.", "Water & sanitation", "🚰", url = "https://www.epa.gov/sites/default/files/2017-09/documents/emergency_disinfection_of_drinking_water_sept2017.pdf", mb = 1),
        LibrarySuggestion("post_disaster", "Post Disaster Resource Library", "A collection of guides for life after a disaster.", "Preparedness", "🌪️", kiwix = "zimgit-post-disaster_en", mb = 645),
        LibrarySuggestion("are_you_ready", "Are You Ready? citizen guide", "FEMA’s guide to preparing for each kind of disaster. PDF.", "Preparedness", "🧭", url = "https://www.ready.gov/sites/default/files/2021-11/are-you-ready-guide.pdf", mb = 4),
        LibrarySuggestion("canning", "USDA Guide to Home Canning", "Tested times and methods for canning food safely.", "Food & garden", "🫙", kiwix = "usda-2015_en", mb = 20),
        LibrarySuggestion("food_preppers", "Food for Preppers", "Recipes and techniques for preparing and keeping food.", "Food & garden", "🍞", kiwix = "zimgit-food-preparation_en", mb = 98),
        LibrarySuggestion("gardening", "Gardening questions & answers", "Growing food, soil, pests and pruning, answered by the Stack Exchange community.", "Food & garden", "🌱", kiwix = "gardening.stackexchange.com_en_all", mb = 930),
        LibrarySuggestion("cooking", "Cooking questions & answers", "Cooking, substitutions, preserving and food safety.", "Food & garden", "🍲", kiwix = "cooking.stackexchange.com_en_all", mb = 240),
        LibrarySuggestion("ifixit", "iFixit repair guides", "Step-by-step repairs with photos: phones, appliances, cars, tools, clothing.", "Shelter & repair", "🔧", kiwix = "ifixit_en_all", mb = 4260),
        LibrarySuggestion("diy", "Home improvement questions & answers", "Plumbing, wiring, heating and structure of a house.", "Shelter & repair", "🏠", kiwix = "diy.stackexchange.com_en_all", mb = 2090),
        LibrarySuggestion("mechanics", "Vehicle repair questions & answers", "Cars, trucks and motorcycles: diagnosing and fixing.", "Shelter & repair", "🚗", kiwix = "mechanics.stackexchange.com_en_all", mb = 340),
        LibrarySuggestion("appropedia", "Appropedia", "Low-cost, do-it-yourself solutions for water, energy, building and farming.", "Shelter & repair", "🛠️", kiwix = "appropedia_en_all", flavour = "maxi", mb = 580),
        LibrarySuggestion("knots", "A Library of Knots", "Illustrated books on knots, ladders and splices.", "Navigation & survival", "🪢", kiwix = "zimgit-knots_en", mb = 28),
        LibrarySuggestion("outdoors", "Outdoors questions & answers", "Camping, water, navigation, wildlife and cold weather.", "Navigation & survival", "🏕️", kiwix = "outdoors.stackexchange.com_en_all", mb = 140),
        LibrarySuggestion("wikivoyage", "Wikivoyage travel guide", "Places, transport, local risks and phrasebooks for the whole world.", "Navigation & survival", "🧳", kiwix = "wikivoyage_en_all", flavour = "maxi", mb = 1080),
        LibrarySuggestion("woodcraft", "Woodcraft and Camping", "Nessmuk’s classic on living simply outdoors. Old book: its first aid is out of date. EPUB.", "Navigation & survival", "🪓", url = "https://www.gutenberg.org/ebooks/34607.epub.images", mb = 1),
        LibrarySuggestion("ham", "Amateur radio questions & answers", "Antennas, propagation, licensing and equipment.", "Power & radio", "📻", kiwix = "ham.stackexchange.com_en_all", mb = 77),
        LibrarySuggestion("energypedia", "Energypedia", "Solar, wind, cooking energy and small power systems.", "Power & radio", "☀️", kiwix = "energypedia_en_all", flavour = "maxi", mb = 800),
        LibrarySuggestion("wikipedia_top", "Wikipedia: the best articles", "A selection of the most important articles, with pictures.", "Reference", "🌍", kiwix = "wikipedia_en_top", flavour = "maxi", mb = 7750),
        LibrarySuggestion("wikipedia_mini", "Wikipedia: every article, short", "The introduction of all English articles, without pictures.", "Reference", "🌍", kiwix = "wikipedia_en_all", flavour = "mini", mb = 14390),
        LibrarySuggestion("wikipedia_full", "Wikipedia: everything", "The whole English Wikipedia with pictures. Needs a large disk.", "Reference", "🌍", kiwix = "wikipedia_en_all", flavour = "maxi", mb = 127420),
        LibrarySuggestion("wikipedia_fr", "Wikipédia : tous les articles, version courte", "L’introduction de tous les articles en français, sans images.", "Reference", "🌍", kiwix = "wikipedia_fr_all", flavour = "mini", mb = 5670, lang = "fr"),
        LibrarySuggestion("wikibooks", "Wikibooks", "Free textbooks and how-to books, including a cookbook.", "Reference", "📚", kiwix = "wikibooks_en_all", flavour = "maxi", mb = 4740),
        LibrarySuggestion("wiktionary", "Simple English dictionary", "A small dictionary in plain English.", "Reference", "🔤", kiwix = "wiktionary_en-simple_all", flavour = "nopic", mb = 31),
        LibrarySuggestion("vikidia", "Vikidia for children", "An encyclopedia for 8 to 13 year olds.", "School & kids", "🧒", kiwix = "vikidia_en_all", flavour = "maxi", mb = 80),
        LibrarySuggestion("alice", "Alice’s Adventures in Wonderland", "Lewis Carroll. EPUB from Project Gutenberg.", "School & kids", "🐇", url = "https://www.gutenberg.org/ebooks/11.epub.images", mb = 1),
        LibrarySuggestion("robinson", "Robinson Crusoe", "Daniel Defoe. EPUB from Project Gutenberg.", "Stories & games", "🏝️", url = "https://www.gutenberg.org/ebooks/521.epub.images", mb = 1),
        LibrarySuggestion("sherlock", "The Adventures of Sherlock Holmes", "Arthur Conan Doyle. EPUB from Project Gutenberg.", "Stories & games", "🔎", url = "https://www.gutenberg.org/ebooks/1661.epub.images", mb = 1),
        LibrarySuggestion("treasure", "Treasure Island", "Robert Louis Stevenson. EPUB from Project Gutenberg.", "Stories & games", "🏴‍☠️", url = "https://www.gutenberg.org/ebooks/120.epub.images", mb = 49)
    )
}
