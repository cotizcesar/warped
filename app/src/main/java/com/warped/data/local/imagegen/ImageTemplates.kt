package com.warped.data.local.imagegen

import java.util.Locale

/** Two-language text for template content (the app ships EN + ES). */
data class L10n(val en: String, val es: String) {
    fun get(locale: Locale = Locale.getDefault()): String = if (locale.language == "es") es else en
}

/** A chip answer: what the user sees, and the English words CLIP understands best. */
data class TemplateOption(val label: L10n, val value: String)

/**
 * One guided question. Free text is always allowed (typed answers are passed
 * through as-is); options give one-tap English-friendly answers. [default]
 * is used when the user skips.
 */
data class TemplateQuestion(
    val id: String,
    val text: L10n,
    val placeholder: L10n,
    val options: List<TemplateOption> = emptyList(),
    val default: String,
)

/**
 * A ChatGPT-style creation template for the on-device SD-Turbo model.
 * [recipe] uses `{questionId}` slots and is written for what a 1-step,
 * 512 px model does well (no legible text, clear single subject).
 */
data class ImageTemplate(
    val id: String,
    val title: L10n,
    val description: L10n,
    val questions: List<TemplateQuestion>,
    val recipe: String,
    val category: Category = Category.TEMPLATES,
    /**
     * Non-null for photo templates (img2img): how far the result may drift
     * from the user's photo. ~0.75 keeps it recognisable, ~0.85 restyles hard.
     */
    val photoStrength: Float? = null,
) {
    val needsPhoto: Boolean get() = photoStrength != null

    enum class Category { TRENDING, TEMPLATES }

    /** Final English prompt; blank/skipped answers fall back to each question's default. */
    fun buildPrompt(answers: Map<String, String>): String {
        var out = recipe
        questions.forEach { q ->
            val a = answers[q.id]?.trim()?.takeIf { it.isNotEmpty() } ?: q.default
            out = out.replace("{${q.id}}", a)
        }
        return out.replace(Regex("\\s+"), " ").replace(" ,", ",").trim()
    }

    /** What the user's chat bubble shows: each question and their answer (skips omitted). */
    fun summary(answerLabels: Map<String, String>, locale: Locale = Locale.getDefault()): String =
        buildString {
            append(title.get(locale))
            questions.forEach { q ->
                val a = answerLabels[q.id]?.trim().orEmpty()
                if (a.isNotEmpty()) append("\n\n› ").append(q.text.get(locale)).append("\n").append(a)
            }
        }
}

private fun o(en: String, es: String, value: String = en.lowercase()) = TemplateOption(L10n(en, es), value)

private val STYLE_ART = listOf(
    o("Watercolor", "Acuarela", "soft watercolor painting"),
    o("Flat vector", "Vector plano", "flat vector illustration, clean shapes"),
    o("Children's book", "Libro infantil", "children's book illustration, gouache"),
    o("Anime", "Anime", "anime style, cel shading"),
    o("Pencil sketch", "Boceto a lápiz", "detailed pencil sketch"),
    o("Oil painting", "Óleo", "oil painting, visible brush strokes"),
)

private fun q1(id: String, en: String, es: String, phEn: String, phEs: String, default: String, options: List<TemplateOption> = emptyList()) =
    TemplateQuestion(id, L10n(en, es), L10n(phEn, phEs), options, default)

/** Trending looks that work from text alone (photo-based ones need img2img, see research note). */
private val TRENDING = listOf(
    ImageTemplate(
        id = "aerial", title = L10n("Aerial view", "Vista aérea"),
        description = L10n("A drone shot looking straight down at something tiny in a big space.", "Una foto de dron mirando hacia abajo a algo pequeño en un gran espacio."),
        questions = listOf(
            q1("subject", "What is seen from above?", "¿Qué se ve desde arriba?", "A small dog, a red car…", "Un perrito, un coche rojo…", "a small dog"),
            q1("ground", "On what ground?", "¿Sobre qué suelo?", "Or describe it…", "O descríbelo…", "green grass lawn",
                listOf(o("Grass", "Pasto", "green grass lawn"), o("Sand", "Arena", "sandy beach"), o("Snow", "Nieve", "fresh snow"), o("Water", "Agua", "turquoise water"))),
        ),
        recipe = "aerial drone photo looking straight down at {subject} on {ground}, subject small in frame, sharp, natural light",
        category = ImageTemplate.Category.TRENDING,
    ),
    ImageTemplate(
        id = "collector_tin", title = L10n("Collector's tin", "Lata de coleccionista"),
        description = L10n("An open vintage tin full of tiny souvenirs about a theme.", "Una lata vintage abierta llena de pequeños recuerdos sobre un tema."),
        questions = listOf(q1("theme", "What is the tin about?", "¿De qué trata la lata?", "A trip to the mountains, my cat…", "Un viaje a la montaña, mi gato…", "a hiking trip in the mountains")),
        recipe = "open vintage metal tin box filled with miniature souvenirs about {theme}, small photos, stickers, tiny figurines, flat lay top view, detailed, soft studio light",
        category = ImageTemplate.Category.TRENDING,
    ),
    ImageTemplate(
        id = "sketch", title = L10n("Sketch", "Dibujo"),
        description = L10n("A simple hand-drawn doodle with a few flat colors.", "Un garabato sencillo dibujado a mano con pocos colores."),
        questions = listOf(q1("subject", "What should be drawn?", "¿Qué dibujamos?", "A daisy and a bee…", "Una margarita y una abeja…", "a daisy flower with a little bee")),
        recipe = "simple childlike doodle of {subject}, black marker line drawing, a few flat color fills, plain white paper background",
        category = ImageTemplate.Category.TRENDING,
    ),
    ImageTemplate(
        id = "retro80s", title = L10n("'80s photo", "Foto de los 80"),
        description = L10n("A grainy flash photo straight out of the 1980s.", "Una foto con flash y grano, sacada de los años 80."),
        questions = listOf(q1("scene", "What is in the photo?", "¿Qué hay en la foto?", "A woman in a denim jacket…", "Una mujer con chaqueta de mezclilla…", "a woman in a denim jacket and sunglasses")),
        recipe = "1980s film photograph of {scene}, on-camera flash, grainy, faded warm colors, retro fashion, candid",
        category = ImageTemplate.Category.TRENDING,
    ),
    ImageTemplate(
        id = "miniature", title = L10n("Tiny world", "Mundo en miniatura"),
        description = L10n("A cute isometric diorama of any place.", "Un diorama isométrico y tierno de cualquier lugar."),
        questions = listOf(q1("place", "Which place?", "¿Qué lugar?", "A coffee shop, my city…", "Una cafetería, mi ciudad…", "a cozy coffee shop")),
        recipe = "isometric miniature diorama of {place}, tilt-shift, tiny people, cute 3d render, soft lighting, pastel colors",
        category = ImageTemplate.Category.TRENDING,
    ),
    ImageTemplate(
        id = "clay", title = L10n("Claymation", "Plastilina"),
        description = L10n("A handmade stop-motion clay character.", "Un personaje de plastilina hecho a mano, estilo stop-motion."),
        questions = listOf(q1("subject", "Who or what?", "¿Quién o qué?", "A penguin chef…", "Un pingüino cocinero…", "a penguin chef")),
        recipe = "claymation figure of {subject}, plasticine stop-motion style, handmade fingerprints texture, soft studio light, colorful set",
        category = ImageTemplate.Category.TRENDING,
    ),
    ImageTemplate(
        id = "anime_scene", title = L10n("Anime scene", "Escena anime"),
        description = L10n("A frame from a 90s anime.", "Un fotograma de un anime de los 90."),
        questions = listOf(q1("scene", "What happens in the scene?", "¿Qué pasa en la escena?", "A girl with orange hair, surprised…", "Una chica pelirroja, sorprendida…", "a girl with orange hair looking surprised")),
        recipe = "{scene}, 90s anime screenshot, cel shading, expressive face, soft colors, detailed background",
        category = ImageTemplate.Category.TRENDING,
    ),
)

/**
 * "What is in your photo?" — asked after the photo is chosen. Tested on the
 * bundle: without a subject, strong restyles drift away from the person;
 * with it, identity cues (age, beard, hair) survive.
 */
private val PHOTO_SUBJECT = TemplateQuestion(
    "subject", L10n("What is in your photo?", "¿Qué hay en tu foto?"),
    L10n("An old man with a white beard…", "Un señor mayor con barba blanca…"),
    listOf(
        o("A man", "Un hombre", "portrait of a man"), o("A woman", "Una mujer", "portrait of a woman"),
        o("A child", "Un niño", "portrait of a child"), o("A couple", "Una pareja", "two people together"),
        o("A dog", "Un perro", "a dog"), o("A cat", "Un gato", "a cat"),
        o("A landscape", "Un paisaje", "a landscape"),
    ),
    default = "a person",
)

/** Restyle-your-photo looks (img2img on the photo; recipes are style-first for CLIP). */
private val PHOTO = listOf(
    ImageTemplate(
        id = "photo_anime", title = L10n("Anime version", "Versión anime"),
        description = L10n("Turn your photo into a 90s anime frame.", "Convierte tu foto en un fotograma de anime de los 90."),
        questions = listOf(PHOTO_SUBJECT),
        recipe = "90s anime screenshot, cel shading, flat colors, clean line art, {subject}",
        category = ImageTemplate.Category.TRENDING, photoStrength = 0.85f,
    ),
    ImageTemplate(
        id = "photo_watercolor", title = L10n("Watercolor", "Acuarela"),
        description = L10n("Repaint your photo as a soft watercolor.", "Repinta tu foto como una acuarela suave."),
        questions = listOf(PHOTO_SUBJECT),
        recipe = "watercolor painting, soft washes, paper texture, delicate brush strokes, pastel colors, {subject}",
        category = ImageTemplate.Category.TRENDING, photoStrength = 0.9f,
    ),
    ImageTemplate(
        id = "photo_oil", title = L10n("Oil painting", "Óleo"),
        description = L10n("Your photo as a classical oil painting.", "Tu foto como un óleo clásico."),
        questions = listOf(PHOTO_SUBJECT),
        recipe = "classical oil painting, visible brush strokes, rich warm colors, museum masterpiece, {subject}",
        category = ImageTemplate.Category.TRENDING, photoStrength = 0.9f,
    ),
    ImageTemplate(
        id = "photo_sketch", title = L10n("Pencil sketch", "Boceto a lápiz"),
        description = L10n("A hand-drawn graphite version of your photo.", "Una versión a lápiz de tu foto, dibujada a mano."),
        questions = listOf(PHOTO_SUBJECT),
        recipe = "detailed graphite pencil sketch, cross hatching, black and white drawing on white paper, {subject}",
        category = ImageTemplate.Category.TRENDING, photoStrength = 0.8f,
    ),
    ImageTemplate(
        id = "photo_cartoon3d", title = L10n("3D cartoon", "Caricatura 3D"),
        description = L10n("Your photo as a cute animated-movie character.", "Tu foto como un personaje tierno de película animada."),
        questions = listOf(PHOTO_SUBJECT),
        recipe = "3d animated movie character, cute cartoon, big expressive eyes, soft lighting, colorful render, {subject}",
        category = ImageTemplate.Category.TRENDING, photoStrength = 0.8f,
    ),
    ImageTemplate(
        id = "photo_80s", title = L10n("'80s flashback", "Flashback de los 80"),
        description = L10n("Send your photo back to the 1980s.", "Lleva tu foto de vuelta a los años 80."),
        questions = listOf(PHOTO_SUBJECT),
        recipe = "1980s film photograph, on-camera flash, grainy, faded warm colors, retro 80s fashion, {subject}",
        category = ImageTemplate.Category.TRENDING, photoStrength = 0.85f,
    ),
)

object ImageTemplates {
    val ALL: List<ImageTemplate> get() = PHOTO + TRENDING + BASE

    private val BASE: List<ImageTemplate> = listOf(
        ImageTemplate(
            id = "illustration",
            title = L10n("Illustration", "Ilustración"),
            description = L10n(
                "Turn an idea into an illustration with a clear subject, composition and mood.",
                "Convierte una idea en una ilustración con un sujeto claro, buena composición y ambiente.",
            ),
            questions = listOf(
                TemplateQuestion(
                    "idea", L10n("What idea or message do you want to show?", "¿Qué idea, concepto o mensaje quieres representar?"),
                    L10n("Describe your idea in a few words…", "Describe tu idea en pocas palabras…"),
                    default = "a peaceful day",
                ),
                TemplateQuestion(
                    "subject", L10n("What should the illustration feature?", "¿Qué debería protagonizar la ilustración?"),
                    L10n("Or type your own…", "O escribe la tuya…"),
                    listOf(
                        o("A person", "Una persona", "a person"), o("An animal", "Un animal", "a cute animal"),
                        o("A scene or landscape", "Una escena o paisaje", "a scenic landscape"), o("An object", "Un objeto", "a single object"),
                    ),
                    default = "a scenic landscape",
                ),
                TemplateQuestion(
                    "style", L10n("Which visual style?", "¿Qué estilo visual?"),
                    L10n("Or describe a style…", "O describe un estilo…"), STYLE_ART, default = "soft watercolor painting",
                ),
            ),
            recipe = "illustration of {subject} expressing {idea}, {style}, clear composition, harmonious colors, high quality",
        ),
        ImageTemplate(
            id = "poster",
            title = L10n("Poster", "Póster"),
            description = L10n(
                "A bold, graphic poster image (no text — add titles later in any editor).",
                "Una imagen de póster gráfica y llamativa (sin texto: añade títulos luego en cualquier editor).",
            ),
            questions = listOf(
                TemplateQuestion(
                    "subject", L10n("What is the main element?", "¿Cuál es el elemento principal?"),
                    L10n("A red poppy, a city skyline…", "Una amapola roja, una ciudad…"),
                    listOf(o("A flower", "Una flor", "a single large flower"), o("A city", "Una ciudad", "a city skyline"), o("Mountains", "Montañas", "mountains"), o("Abstract shapes", "Formas abstractas", "abstract geometric shapes")),
                    default = "a single large flower",
                ),
                TemplateQuestion(
                    "style", L10n("Which poster style?", "¿Qué estilo de póster?"), L10n("Or describe a style…", "O describe un estilo…"),
                    listOf(o("Retro", "Retro", "retro 1970s poster, grain"), o("Minimal", "Minimalista", "minimalist poster, lots of negative space"), o("Art deco", "Art déco", "art deco poster"), o("Swiss", "Suizo", "swiss style poster, bold geometry")),
                    default = "minimalist poster, lots of negative space",
                ),
                TemplateQuestion(
                    "palette", L10n("Which colors?", "¿Qué colores?"), L10n("Or name your colors…", "O di tus colores…"),
                    listOf(o("Warm", "Cálidos", "warm orange and red palette"), o("Cool", "Fríos", "cool blue and teal palette"), o("Pastel", "Pastel", "pastel palette"), o("Black & white", "Blanco y negro", "black and white")),
                    default = "warm orange and red palette",
                ),
            ),
            recipe = "poster artwork of {subject}, {style}, {palette}, centered composition, print design, graphic shapes only",
        ),
        ImageTemplate(
            id = "logo",
            title = L10n("Logo", "Logo"),
            description = L10n("A simple emblem or badge for a brand, club or project.", "Un emblema o insignia sencilla para una marca, club o proyecto."),
            questions = listOf(
                TemplateQuestion(
                    "symbol", L10n("What should the symbol be?", "¿Qué símbolo debería tener?"), L10n("A fox, a coffee cup, a rocket…", "Un zorro, una taza de café, un cohete…"),
                    default = "a fox head",
                ),
                TemplateQuestion(
                    "style", L10n("Which logo style?", "¿Qué estilo de logo?"), L10n("Or describe a style…", "O describe un estilo…"),
                    listOf(o("Round badge", "Insignia redonda", "circular badge emblem"), o("Line art", "Línea", "minimal line art logo"), o("Mascot", "Mascota", "friendly mascot logo"), o("Geometric", "Geométrico", "geometric logo mark")),
                    default = "circular badge emblem",
                ),
                TemplateQuestion(
                    "color", L10n("Main color?", "¿Color principal?"), L10n("Or type a color…", "O escribe un color…"),
                    listOf(o("Navy", "Azul marino", "navy blue"), o("Red", "Rojo", "red"), o("Green", "Verde", "green"), o("Black", "Negro", "black")),
                    default = "navy blue",
                ),
            ),
            recipe = "{style} of {symbol}, {color} on white background, vector, flat, simple, centered, professional logo design, iconic symbol",
        ),
        ImageTemplate(
            id = "sticker",
            title = L10n("Sticker", "Sticker"),
            description = L10n("A cute die-cut sticker of anything you like.", "Un sticker troquelado y tierno de lo que quieras."),
            questions = listOf(
                TemplateQuestion("subject", L10n("What is the sticker of?", "¿De qué es el sticker?"), L10n("A sleepy cat, a taco…", "Un gato dormilón, un taco…"), default = "a happy cat"),
                TemplateQuestion(
                    "style", L10n("Which style?", "¿Qué estilo?"), L10n("Or describe a style…", "O describe un estilo…"),
                    listOf(o("Kawaii", "Kawaii", "kawaii chibi"), o("Cartoon", "Caricatura", "bold cartoon"), o("3D clay", "Plastilina 3D", "3d clay render"), o("Pixel art", "Pixel art", "pixel art")),
                    default = "kawaii chibi",
                ),
            ),
            recipe = "die-cut sticker of {subject}, {style}, thick white border, simple white background, vibrant colors",
        ),
        ImageTemplate(
            id = "interior",
            title = L10n("Interior design", "Diseño de interiores"),
            description = L10n("Picture a room in the style you want.", "Imagina una habitación con el estilo que quieras."),
            questions = listOf(
                TemplateQuestion(
                    "room", L10n("Which room?", "¿Qué habitación?"), L10n("Or describe the space…", "O describe el espacio…"),
                    listOf(o("Living room", "Sala", "living room"), o("Bedroom", "Dormitorio", "bedroom"), o("Kitchen", "Cocina", "kitchen"), o("Home office", "Oficina", "home office")),
                    default = "living room",
                ),
                TemplateQuestion(
                    "style", L10n("Which style?", "¿Qué estilo?"), L10n("Or describe a style…", "O describe un estilo…"),
                    listOf(o("Scandinavian", "Nórdico", "scandinavian"), o("Industrial", "Industrial", "industrial loft"), o("Boho", "Boho", "bohemian"), o("Minimalist", "Minimalista", "minimalist")),
                    default = "scandinavian",
                ),
                TemplateQuestion(
                    "view", L10n("How should it look?", "¿Cómo debería verse?"), L10n("Or describe the view…", "O describe la vista…"),
                    listOf(o("Isometric 3D", "Isométrico 3D", "isometric 3d cutaway render"), o("Real photo", "Foto real", "interior photography, wide angle")),
                    default = "isometric 3d cutaway render",
                ),
            ),
            recipe = "{style} {room}, {view}, natural light, plants, cozy, detailed",
        ),
        ImageTemplate(
            id = "landscape",
            title = L10n("Landscape", "Paisaje"),
            description = L10n("A place, a time of day and a mood.", "Un lugar, una hora del día y un ambiente."),
            questions = listOf(
                TemplateQuestion(
                    "place", L10n("Where?", "¿Dónde?"), L10n("Or describe a place…", "O describe un lugar…"),
                    listOf(o("Beach", "Playa", "tropical beach"), o("Mountains", "Montañas", "snowy mountains"), o("Forest", "Bosque", "misty forest"), o("City", "Ciudad", "city street"), o("Desert", "Desierto", "desert dunes")),
                    default = "snowy mountains",
                ),
                TemplateQuestion(
                    "time", L10n("What time of day?", "¿A qué hora del día?"), L10n("Or describe the light…", "O describe la luz…"),
                    listOf(o("Sunrise", "Amanecer", "at sunrise"), o("Midday", "Mediodía", "at midday"), o("Sunset", "Atardecer", "at golden hour sunset"), o("Night", "Noche", "at night under the stars")),
                    default = "at golden hour sunset",
                ),
                TemplateQuestion(
                    "style", L10n("Which look?", "¿Qué aspecto?"), L10n("Or describe a style…", "O describe un estilo…"),
                    listOf(o("Photo", "Foto", "landscape photography, sharp, detailed"), o("Oil painting", "Óleo", "oil painting"), o("Anime", "Anime", "anime background art")),
                    default = "landscape photography, sharp, detailed",
                ),
            ),
            recipe = "{place} {time}, {style}, beautiful lighting, wide view",
        ),
        ImageTemplate(
            id = "character",
            title = L10n("Character", "Personaje"),
            description = L10n("An imagined person or hero (not a real person).", "Una persona o héroe imaginario (no una persona real)."),
            questions = listOf(
                TemplateQuestion("who", L10n("Who is the character?", "¿Quién es el personaje?"), L10n("An old sailor, a space explorer…", "Un viejo marinero, una exploradora espacial…"), default = "a friendly explorer"),
                TemplateQuestion(
                    "style", L10n("Which style?", "¿Qué estilo?"), L10n("Or describe a style…", "O describe un estilo…"),
                    listOf(o("Studio photo", "Foto de estudio", "studio portrait photo, soft light"), o("Comic", "Cómic", "comic book art"), o("Anime", "Anime", "anime style"), o("Oil painting", "Óleo", "classical oil portrait")),
                    default = "studio portrait photo, soft light",
                ),
            ),
            recipe = "portrait of {who}, {style}, expressive face, detailed",
        ),
        ImageTemplate(
            id = "product",
            title = L10n("Product photo", "Foto de producto"),
            description = L10n("A clean product shot for a catalog or post.", "Una foto de producto limpia para un catálogo o publicación."),
            questions = listOf(
                TemplateQuestion("product", L10n("What product?", "¿Qué producto?"), L10n("A ceramic mug, sneakers…", "Una taza de cerámica, unas zapatillas…"), default = "a ceramic mug"),
                TemplateQuestion(
                    "setting", L10n("Where is it placed?", "¿Dónde está colocado?"), L10n("Or describe the setting…", "O describe el escenario…"),
                    listOf(o("White studio", "Estudio blanco", "on a seamless white background"), o("Wooden table", "Mesa de madera", "on a wooden table"), o("Nature", "Naturaleza", "on a mossy rock in nature"), o("Marble", "Mármol", "on a marble surface")),
                    default = "on a seamless white background",
                ),
            ),
            recipe = "product photo of {product} {setting}, studio lighting, soft shadow, sharp focus, commercial photography",
        ),
        ImageTemplate(
            id = "creature",
            title = L10n("Fantasy creature", "Criatura fantástica"),
            description = L10n("Invent a creature and its world.", "Inventa una criatura y su mundo."),
            questions = listOf(
                TemplateQuestion("creature", L10n("Describe the creature", "Describe la criatura"), L10n("A tiny dragon made of leaves…", "Un dragón diminuto hecho de hojas…"), default = "a tiny dragon"),
                TemplateQuestion(
                    "world", L10n("Where does it live?", "¿Dónde vive?"), L10n("Or describe its world…", "O describe su mundo…"),
                    listOf(o("Enchanted forest", "Bosque encantado", "in an enchanted forest"), o("Ocean", "Océano", "under the ocean"), o("Clouds", "Nubes", "among the clouds"), o("Volcano", "Volcán", "near a volcano")),
                    default = "in an enchanted forest",
                ),
                TemplateQuestion("style", L10n("Which style?", "¿Qué estilo?"), L10n("Or describe a style…", "O describe un estilo…"), STYLE_ART, default = "digital painting"),
            ),
            recipe = "{creature} {world}, {style}, fantasy art, magical atmosphere, detailed",
        ),
    )

    fun byId(id: String): ImageTemplate? = ALL.firstOrNull { it.id == id }
}
