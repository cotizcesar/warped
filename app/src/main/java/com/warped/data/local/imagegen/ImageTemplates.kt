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
        recipe = "top-down aerial drone photograph looking straight down at {subject} on {ground}, small subject centered in wide frame, crisp shadow, natural sunlight, sharp focus, high detail",
        category = ImageTemplate.Category.TRENDING,
    ),
    ImageTemplate(
        id = "collector_tin", title = L10n("Collector's tin", "Lata de coleccionista"),
        description = L10n("An open vintage tin full of tiny souvenirs about a theme.", "Una lata vintage abierta llena de pequeños recuerdos sobre un tema."),
        questions = listOf(q1("theme", "What is the tin about?", "¿De qué trata la lata?", "A trip to the mountains, my cat…", "Un viaje a la montaña, mi gato…", "a hiking trip in the mountains")),
        recipe = "overhead flat lay photograph of an open vintage metal tin box neatly filled with tiny tactile souvenirs about {theme}, miniature figurines, stickers, keepsakes, soft natural studio lighting, sharp focus, rich detail",
        category = ImageTemplate.Category.TRENDING,
    ),
    ImageTemplate(
        id = "sketch", title = L10n("Sketch", "Dibujo"),
        description = L10n("A simple hand-drawn doodle with a few flat colors.", "Un garabato sencillo dibujado a mano con pocos colores."),
        questions = listOf(q1("subject", "What should be drawn?", "¿Qué dibujamos?", "A daisy and a bee…", "Una margarita y una abeja…", "a daisy flower with a little bee")),
        recipe = "charming hand-drawn black marker illustration of {subject}, clean expressive ink line art, playful flat color fills, crisp white sketchbook paper background, centered composition",
        category = ImageTemplate.Category.TRENDING,
    ),
    ImageTemplate(
        id = "retro80s", title = L10n("'80s photo", "Foto de los 80"),
        description = L10n("A grainy flash photo straight out of the 1980s.", "Una foto con flash y grano, sacada de los años 80."),
        questions = listOf(q1("scene", "What is in the photo?", "¿Qué hay en la foto?", "A woman in a denim jacket…", "Una mujer con chaqueta de mezclilla…", "a woman in a denim jacket and sunglasses")),
        recipe = "authentic 1980s 35mm film photograph of {scene}, direct on-camera flash, fine Kodachrome film grain, warm nostalgic tones, retro 1980s fashion, candid composition, sharp focus",
        category = ImageTemplate.Category.TRENDING,
    ),
    ImageTemplate(
        id = "miniature", title = L10n("Tiny world", "Mundo en miniatura"),
        description = L10n("A cute isometric diorama of any place.", "Un diorama isométrico y tierno de cualquier lugar."),
        questions = listOf(q1("place", "Which place?", "¿Qué lugar?", "A coffee shop, my city…", "Una cafetería, mi ciudad…", "a cozy coffee shop")),
        recipe = "isometric tilt-shift miniature 3d diorama of {place}, cutaway architectural block, tiny detailed props and miniature people, warm cozy glow, soft pastel studio lighting, ultra detailed render",
        category = ImageTemplate.Category.TRENDING,
    ),
    ImageTemplate(
        id = "clay", title = L10n("Claymation", "Plastilina"),
        description = L10n("A handmade stop-motion clay character.", "Un personaje de plastilina hecho a mano, estilo stop-motion."),
        questions = listOf(q1("subject", "Who or what?", "¿Quién o qué?", "A penguin chef…", "Un pingüino cocinero…", "a penguin chef")),
        recipe = "handcrafted stop-motion claymation figure of {subject}, sculpted plasticine with subtle fingerprint textures, colorful miniature studio set, warm rim lighting, shallow depth of field, sharp focus",
        category = ImageTemplate.Category.TRENDING,
    ),
    ImageTemplate(
        id = "anime_scene", title = L10n("Anime scene", "Escena anime"),
        description = L10n("A frame from a 90s anime.", "Un fotograma de un anime de los 90."),
        questions = listOf(q1("scene", "What happens in the scene?", "¿Qué pasa en la escena?", "A girl with orange hair, surprised…", "Una chica pelirroja, sorprendida…", "a girl with orange hair looking surprised")),
        recipe = "{scene}, cinematic 1990s hand-drawn anime film still, crisp cel shading, luminous painterly background, expressive eyes, warm golden hour lighting, detailed artwork",
        category = ImageTemplate.Category.TRENDING,
    ),
    ImageTemplate(
        id = "cyberpunk", title = L10n("Neon cyberpunk", "Cyberpunk neón"),
        description = L10n("A rain-slicked futuristic scene glowing with neon light.", "Una escena futurista bajo la lluvia iluminada con luces de neón."),
        questions = listOf(
            q1("subject", "What is in the scene?", "¿Qué aparece en la escena?", "A street food stall, a motorcycle…", "Un puesto de comida, una moto…", "a futuristic street food stall"),
            q1("palette", "Main neon glow?", "¿Brillo neón principal?", "Or choose colors…", "O elige colores…", "cyan and magenta neon lights",
                listOf(
                    o("Cyan & magenta", "Cian y magenta", "cyan and magenta neon lights"),
                    o("Amber & teal", "Ámbar y turquesa", "warm amber and teal neon lights"),
                    o("Electric blue", "Azul eléctrico", "electric blue and violet neon lights"),
                )),
        ),
        recipe = "cinematic cyberpunk night scene of {subject} in a rain-slicked futuristic alley, {palette}, wet reflective asphalt, atmospheric volumetric mist, dramatic rim lighting, ultra detailed sci-fi art",
        category = ImageTemplate.Category.TRENDING,
    ),
    ImageTemplate(
        id = "pixel_art", title = L10n("Pixel art", "Pixel art"),
        description = L10n("A vibrant 16-bit retro game scene.", "Una escena vibrante estilo videojuego retro de 16 bits."),
        questions = listOf(
            q1("scene", "What world or scene?", "¿Qué mundo o escena?", "A floating island cottage, a dragon's castle…", "Una cabaña en una isla flotante, un castillo…", "a cozy fantasy cottage on a floating island"),
            q1("mood", "Time & mood?", "¿Hora y ambiente?", "Or describe it…", "O descríbelo…", "at warm golden sunset",
                listOf(
                    o("Sunset", "Atardecer", "at warm golden sunset"),
                    o("Starry night", "Noche estrellada", "under a starry night sky with glowing lanterns"),
                    o("Sunny day", "Día soleado", "on a bright sunny day with fluffy clouds"),
                )),
        ),
        recipe = "16-bit retro pixel art illustration of {scene} {mood}, crisp pixel clusters, rich nostalgic SNES game color palette, charming handcrafted indie game environment, sharp clean details",
        category = ImageTemplate.Category.TRENDING,
    ),
    ImageTemplate(
        id = "papercraft", title = L10n("Paper art", "Arte en papel"),
        description = L10n("A backlit layered paper-cut shadowbox diorama.", "Un diorama de capas de papel recortado con luz cálida."),
        questions = listOf(
            q1("scene", "What is inside the shadowbox?", "¿Qué hay dentro del diorama?", "A fox in a pine forest, a whale in the sea…", "Un zorro en un bosque, una ballena en el mar…", "a fox standing in a pine forest under a crescent moon"),
            q1("palette", "Paper colors?", "¿Colores del papel?", "Or describe colors…", "O describe colores…", "deep teal, warm amber and cream paper",
                listOf(
                    o("Teal & amber", "Turquesa y ámbar", "deep teal, warm amber and cream paper"),
                    o("Sunset coral", "Coral atardecer", "coral pink, warm orange and indigo paper"),
                    o("Forest green", "Verde bosque", "emerald green, sage and warm gold paper"),
                )),
        ),
        recipe = "intricate layered 3d papercraft shadowbox art of {scene}, {palette}, thick textured cardstock layers, warm backlit glow casting crisp soft depth shadows, handmade paper-cut photography",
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
        recipe = "1990s hand-drawn anime film still, crisp cel shading, expressive eyes, clean ink outlines, vibrant harmonious colors, {subject}",
        category = ImageTemplate.Category.TRENDING, photoStrength = 0.82f,
    ),
    ImageTemplate(
        id = "photo_watercolor", title = L10n("Watercolor", "Acuarela"),
        description = L10n("Repaint your photo as a soft watercolor.", "Repinta tu foto como una acuarela suave."),
        questions = listOf(PHOTO_SUBJECT),
        recipe = "fine art watercolor painting, luminous translucent washes, cold-press cotton paper texture, delicate expressive brushwork, natural light, {subject}",
        category = ImageTemplate.Category.TRENDING, photoStrength = 0.85f,
    ),
    ImageTemplate(
        id = "photo_oil", title = L10n("Oil painting", "Óleo"),
        description = L10n("Your photo as a classical oil painting.", "Tu foto como un óleo clásico."),
        questions = listOf(PHOTO_SUBJECT),
        recipe = "classical museum oil painting, rich visible impasto brushstrokes, warm chiaroscuro lighting, subtle canvas texture, timeless masterpiece, {subject}",
        category = ImageTemplate.Category.TRENDING, photoStrength = 0.85f,
    ),
    ImageTemplate(
        id = "photo_sketch", title = L10n("Pencil sketch", "Boceto a lápiz"),
        description = L10n("A hand-drawn graphite version of your photo.", "Una versión a lápiz de tu foto, dibujada a mano."),
        questions = listOf(PHOTO_SUBJECT),
        recipe = "masterful graphite pencil sketch, fine cross hatching, rich tonal shading, clean black and white drawing on textured off-white paper, {subject}",
        category = ImageTemplate.Category.TRENDING, photoStrength = 0.78f,
    ),
    ImageTemplate(
        id = "photo_cartoon3d", title = L10n("3D cartoon", "Caricatura 3D"),
        description = L10n("Your photo as a cute animated-movie character.", "Tu foto como un personaje tierno de película animada."),
        questions = listOf(PHOTO_SUBJECT),
        recipe = "stylized 3d animated feature film character, big expressive eyes, soft cinema rim lighting, clean subsurface shading, vibrant warm render, {subject}",
        category = ImageTemplate.Category.TRENDING, photoStrength = 0.78f,
    ),
    ImageTemplate(
        id = "photo_80s", title = L10n("'80s flashback", "Flashback de los 80"),
        description = L10n("Send your photo back to the 1980s.", "Lleva tu foto de vuelta a los años 80."),
        questions = listOf(PHOTO_SUBJECT),
        recipe = "authentic 1980s 35mm analog film photograph, gentle on-camera flash, warm Kodachrome grain, nostalgic vintage colors, retro 80s fashion, {subject}",
        category = ImageTemplate.Category.TRENDING, photoStrength = 0.82f,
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
            recipe = "bold modernist graphic poster artwork of {subject}, {style}, {palette}, balanced centered composition, crisp screenprint texture, pure graphic shapes, no text",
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
            recipe = "minimalist modern {style} of {symbol}, {color} on pure crisp white background, clean flat vector shapes, perfectly centered, iconic professional brand mark, no text",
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
            recipe = "glossy die-cut vinyl sticker of {subject}, {style}, crisp thick white border, subtle drop shadow, clean solid background, vibrant clean colors, centered",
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
            recipe = "sunlit {style} {room}, {view}, warm natural window light, lush indoor plants, tactile wood and fabric textures, cozy inviting atmosphere, ultra detailed",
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
            recipe = "breathtaking {place} {time}, {style}, dramatic natural lighting, atmospheric depth, rich colors, sharp focus, expansive wide view",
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
            recipe = "cinematic character portrait of {who}, {style}, expressive eyes, balanced key lighting, rich clothing textures, sharp focus, high detail",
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
            recipe = "clean luxury commercial product photograph of {product} {setting}, sculpted soft studio lighting, subtle shadow, tack-sharp focus, refined minimalist composition",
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
            recipe = "enchanting fantasy artwork of {creature} {world}, {style}, luminous magical atmosphere, cinematic sunbeams, intricate painterly detail, vivid harmonious colors",
        ),
        ImageTemplate(
            id = "blueprint",
            title = L10n("Blueprint", "Plano técnico"),
            description = L10n("A crisp white-on-blue architectural or mechanical blueprint.", "Un plano arquitectónico o mecánico en líneas blancas sobre azul."),
            questions = listOf(
                TemplateQuestion("subject", L10n("What should be drafted?", "¿Qué quieres diseñar?"), L10n("A treehouse, a vintage camera, a spaceship…", "Una casa del árbol, una cámara vintage, una nave…"), default = "a cozy modern cabin"),
                TemplateQuestion(
                    "view", L10n("Which view?", "¿Qué vista?"), L10n("Or describe the view…", "O describe la vista…"),
                    listOf(o("Exploded diagram", "Despiece", "exploded technical diagram"), o("Cross section", "Corte transversal", "architectural cross-section"), o("Isometric", "Isométrico", "isometric orthographic projection")),
                    default = "isometric orthographic projection",
                ),
            ),
            recipe = "technical architectural blueprint schematic of {subject}, {view}, crisp white drafting lines on deep Prussian blue cyanotype grid paper, fine geometric precision, clean engineering illustration, no text",
        ),
        ImageTemplate(
            id = "botanical",
            title = L10n("Botanical print", "Lámina botánica"),
            description = L10n("A vintage natural-history illustration on aged parchment.", "Una ilustración botánica vintage sobre papel antiguo."),
            questions = listOf(
                TemplateQuestion("plant", L10n("Which plant or flower?", "¿Qué planta o flor?"), L10n("Wild lavender, monstera leaf, golden sunflower…", "Lavanda silvestre, hoja monstera, girasol…"), default = "wild lavender sprigs and blossoms"),
                TemplateQuestion(
                    "tone", L10n("Paper tone?", "¿Tono del papel?"), L10n("Or describe the background…", "O describe el fondo…"),
                    listOf(o("Warm parchment", "Pergamino cálido", "warm antique cream parchment"), o("Crisp ivory", "Marfil claro", "clean off-white archival paper"), o("Dark botanical", "Fondo oscuro", "deep matte charcoal botanical background")),
                    default = "warm antique cream parchment",
                ),
            ),
            recipe = "19th-century vintage botanical scientific illustration of {plant} on {tone}, delicate watercolor washes and fine ink line work, detailed petals and stems, museum natural history plate, no text",
        ),
        ImageTemplate(
            id = "comic_panel",
            title = L10n("Comic panel", "Viñeta de cómic"),
            description = L10n("A dynamic graphic-novel action scene with halftone ink.", "Una escena dinámica de novela gráfica con tintas y tramas."),
            questions = listOf(
                TemplateQuestion("action", L10n("What happens in the panel?", "¿Qué pasa en la viñeta?"), L10n("A rooftop chase, a hero facing a giant robot…", "Una persecución en tejados, un héroe ante un robot…"), default = "a masked detective standing on a rainy neon rooftop"),
                TemplateQuestion(
                    "era", L10n("Comic style?", "¿Estilo de cómic?"), L10n("Or describe a style…", "O describe un estilo…"),
                    listOf(o("Silver age", "Clásico retro", "classic 1960s American comic book, Ben-Day halftone dots"), o("Modern noir", "Noir moderno", "gritty modern graphic novel, dramatic ink shadows"), o("Manga", "Manga", "high-contrast Japanese manga ink art, dynamic speed lines")),
                    default = "gritty modern graphic novel, dramatic ink shadows",
                ),
            ),
            recipe = "dynamic comic book illustration of {action}, {era}, bold ink outlines, dramatic low-angle perspective, vibrant color grading, cinematic storytelling composition, no speech bubbles, no text",
        ),
        ImageTemplate(
            id = "scifi_concept",
            title = L10n("Sci-Fi world", "Mundo Sci-Fi"),
            description = L10n("Cinematic concept art of a futuristic world or starship.", "Arte conceptual cinematográfico de un mundo futurista o nave."),
            questions = listOf(
                TemplateQuestion("scene", L10n("What is in the world?", "¿Qué hay en este mundo?"), L10n("An orbital glass city, a desert rover base…", "Una ciudad orbital de cristal, una base en el desierto…"), default = "a colossal glass megacity built into a canyon"),
                TemplateQuestion(
                    "atmosphere", L10n("Atmosphere?", "¿Atmósfera?"), L10n("Or describe the sky…", "O describe el cielo…"),
                    listOf(o("Twin suns", "Dos soles", "under twin suns and amber haze"), o("Aurora night", "Noche con aurora", "under a glowing emerald aurora and ringed planet"), o("Stormy mist", "Tormenta", "enveloped in dramatic storm clouds and volumetric light shafts")),
                    default = "under a glowing emerald aurora and ringed planet",
                ),
            ),
            recipe = "epic sci-fi film concept art matte painting of {scene} {atmosphere}, immense architectural scale, sleek futuristic details, atmospheric perspective, cinematic lighting, ultra detailed digital painting",
        ),
        ImageTemplate(
            id = "food_photo",
            title = L10n("Gourmet food", "Foto gastronómica"),
            description = L10n("Magazine-grade food photography with appetizing light.", "Fotografía culinaria de revista con luz apetitosa."),
            questions = listOf(
                TemplateQuestion("dish", L10n("What dish or drink?", "¿Qué plato o bebida?"), L10n("Ramen with soft egg, espresso & croissant, berry tart…", "Ramen con huevo, espresso y croissant, tarta de frutos…"), default = "a steaming bowl of artisanal ramen with toppings"),
                TemplateQuestion(
                    "setting", L10n("Table vibe?", "¿Ambiente de la mesa?"), L10n("Or describe the table…", "O describe la mesa…"),
                    listOf(o("Rustic wood", "Madera rústica", "on a dark rustic wooden table, warm moody side light"), o("Bright café", "Café luminoso", "on a sunlit marble bistro table, bright airy daylight"), o("Overhead flatlay", "Plano cenital", "overhead flat lay on linen cloth, soft natural light")),
                    default = "on a dark rustic wooden table, warm moody side light",
                ),
            ),
            recipe = "editorial gourmet food photography of {dish} {setting}, shallow depth of field, appetizing glistening textures, gentle rising steam, crisp 85mm lens focus, culinary magazine quality",
        ),
        ImageTemplate(
            id = "minimal_wallpaper",
            title = L10n("Phone wallpaper", "Fondo de pantalla"),
            description = L10n("Clean, calming abstract or scenic wallpaper art.", "Un fondo limpio y relajante, abstracto o escénico."),
            questions = listOf(
                TemplateQuestion("motif", L10n("Main motif?", "¿Motivo principal?"), L10n("Silk waves, misty mountain ridge, glowing moon…", "Ondas de seda, sierra con niebla, luna brillante…"), default = "flowing translucent glass ribbons"),
                TemplateQuestion(
                    "palette", L10n("Color palette?", "¿Paleta de colores?"), L10n("Or name your colors…", "O escribe tus colores…"),
                    listOf(o("Midnight indigo", "Índigo nocturno", "deep midnight indigo, slate blue and soft silver"), o("Warm terracotta", "Terracota cálido", "warm terracotta, sand beige and soft apricot"), o("Emerald mist", "Bruma esmeralda", "deep emerald, jade green and pearl white"), o("OLED dark neon", "OLED oscuro", "pure obsidian black with subtle glowing violet accents")),
                    default = "deep midnight indigo, slate blue and soft silver",
                ),
            ),
            recipe = "minimalist ultra-clean aesthetic wallpaper artwork featuring {motif}, {palette}, smooth silky gradients, serene uncluttered composition, subtle studio sheen, crisp modern digital art",
        ),
        ImageTemplate(
            id = "tattoo_emblem",
            title = L10n("Ink emblem", "Emblema en tinta"),
            description = L10n("Fine-line blackwork ink art with crisp symmetry.", "Arte de línea fina en tinta negra con simetría limpia."),
            questions = listOf(
                TemplateQuestion("subject", L10n("Central symbol?", "¿Símbolo central?"), L10n("A wolf and crescent moon, a compass rose, a phoenix…", "Un lobo y luna creciente, una brújula, un fénix…"), default = "a geometric compass rose with laurel leaves"),
                TemplateQuestion(
                    "style", L10n("Ink technique?", "¿Técnica de tinta?"), L10n("Or describe a technique…", "O describe una técnica…"),
                    listOf(o("Fine line", "Línea fina", "delicate fine-line black ink engraving"), o("Dotwork", "Puntillismo", "intricate stipple dotwork shading"), o("Woodcut", "Grabado", "bold vintage woodcut linocut print")),
                    default = "delicate fine-line black ink engraving",
                ),
            ),
            recipe = "symmetrical blackwork ink emblem illustration of {subject}, {style}, crisp pure black ink on clean white paper background, balanced ornament, sharp high contrast line art, no text",
        ),
        ImageTemplate(
            id = "stained_glass",
            title = L10n("Stained glass", "Vitral artístico"),
            description = L10n("Jewel-toned luminous stained-glass window art.", "Arte luminoso de vitral en tonos joya con luz solar."),
            questions = listOf(
                TemplateQuestion("subject", L10n("What is depicted?", "¿Qué representa el vitral?"), L10n("A glowing sun over ocean waves, an owl in a tree…", "Un sol sobre olas del mar, un búho en un árbol…"), default = "a majestic owl perched on a blooming branch under a golden moon"),
                TemplateQuestion(
                    "colors", L10n("Glass tones?", "¿Colores del cristal?"), L10n("Or name glass colors…", "O elige los colores…"),
                    listOf(o("Sapphire & gold", "Zafiro y oro", "rich sapphire blue, amber gold and ruby glass"), o("Emerald & teal", "Esmeralda y turquesa", "luminous emerald, turquoise and violet glass"), o("Sunset rose", "Rosa atardecer", "warm rose, crimson, tangerine and soft cream glass")),
                    default = "rich sapphire blue, amber gold and ruby glass",
                ),
            ),
            recipe = "ornate Art Nouveau stained glass window depicting {subject}, {colors}, bold dark lead cames, brilliant sunlight shining through translucent textured cathedral glass, intricate symmetrical border",
        ),
    )

    fun byId(id: String): ImageTemplate? = ALL.firstOrNull { it.id == id }
}
