package com.nivela.app

import java.text.Normalizer
import java.util.Locale

internal data class MealIdea(
    val id: String,
    val moment: MealMoment,
    val title: String,
    val ingredients: List<String>,
    val preparation: List<String>,
    val minutes: Int,
    val method: String,
    val planDetail: String,
    val hasFish: Boolean = false,
    val family: String = id,
)

private data class RecipePart(
    val id: String,
    val title: String,
    val ingredients: List<String>,
    val steps: List<String>,
    val minutes: Int,
    val method: String,
    val hasFish: Boolean = false,
)

private enum class Starch(val id: String, val ingredient: String, val method: String, val minutes: Int) {
    AREPA("arepa", "Arepa sencilla de maíz", "Calienta la arepa en la plancha y sírvela aparte.", 6),
    OATS("avena", "Avena en hojuelas", "Cuece la avena en agua hasta que esté suave, sin añadir azúcar.", 10),
    BROWN_RICE("arroz", "Arroz integral", "Cuece el arroz integral en agua según el empaque.", 30),
    POTATO("papa", "Papa", "Lava la papa, córtala y hiérvela hasta que esté tierna.", 18),
}

private const val WATER = "Agua"
private const val OLIVE_OIL = "Aceite de oliva"
private const val WASH = "Lava las frutas y verduras con agua corriente antes de cortarlas."
private const val CHICKEN = "Pechuga de pollo"
private const val EGG = "Huevo"
private const val CHEESE = "Queso semigraso firme de leche pasteurizada"
private const val CHICKEN_DONE = "Cocina el pollo hasta que el centro alcance 74 °C."
private const val FISH_DONE = "Cocina el pescado hasta que el centro alcance 63 °C."
private const val EGG_DONE = "Cocina la mezcla de huevo hasta que cuaje por completo y alcance 71 °C."
private const val HARD_EGG = "Hierve el huevo hasta que la clara y la yema estén firmes."

private const val BREAKFAST_PLAN =
    "Tu plan indica una sola harina en el desayuno, distinta del pan. La medida de la harina nombrada en esta receta está por confirmar."
private const val LUNCH_PLAN =
    "Tu plan indica que la harina ocupa un cuarto del plato y que el almuerzo va sin jugo. La medida casera de la harina está por confirmar."
private const val MORNING_PLAN =
    "El plan muestra queso con fruta entera pintona o biche. La medida de la fruta y el queso está por confirmar."
private const val FRUIT_AFTERNOON_PLAN =
    "En las onces, el plan muestra yogur y fruta como una de las opciones. Las medidas están por confirmar."
private const val NUT_AFTERNOON_PLAN =
    "El plan indica 30 g para la opción de frutos secos en las onces. La medida del yogur está por confirmar."
private const val DINNER_PLAN = "Tu plan indica cena sin harina añadida."
private const val SOUP_PLAN = "Esta es una versión de la crema natural de verduras del plan, sin harina añadida."

private data class BreakfastBase(
    val main: RecipePart,
    val fruit: String,
    val starches: List<Starch> = listOf(Starch.AREPA, Starch.OATS),
    val servingStep: String = "Sirve la fruta en trozos o entera, según el tipo de fruta.",
)

private val BreakfastBases = listOf(
    BreakfastBase(
        RecipePart(
            "tortilla-champinones", "Tortilla de champiñones y cebollín",
            listOf(EGG, "Champiñones", "Cebollín", OLIVE_OIL),
            listOf("Saltea los champiñones laminados y el cebollín.", "Añade el huevo batido. $EGG_DONE"), 13, "Sartén",
        ), "Pera verde",
    ),
    BreakfastBase(
        RecipePart(
            "revuelto-pimenton", "Huevos revueltos con pimentón",
            listOf(EGG, "Pimentón", "Cebolla cabezona", OLIVE_OIL),
            listOf("Sofríe el pimentón y la cebolla picados.", "Añade el huevo batido y mezcla a fuego medio. $EGG_DONE"), 12, "Sartén",
        ), "Manzana verde",
    ),
    BreakfastBase(
        RecipePart(
            "huevo-aguacate", "Huevo cocido con aguacate",
            listOf(EGG, "Aguacate", "Limón"),
            listOf(HARD_EGG, "Pela el huevo y acompáñalo con aguacate en láminas y limón."), 13, "Olla",
        ), "Mandarina",
    ),
    BreakfastBase(
        RecipePart(
            "tortilla-brocoli", "Tortilla de brócoli y perejil",
            listOf(EGG, "Brócoli", "Perejil", OLIVE_OIL),
            listOf("Cocina el brócoli al vapor y pícalo en trozos pequeños.", "Mezcla con el huevo y el perejil. $EGG_DONE"), 16, "Sartén",
        ), "Fresas",
    ),
    BreakfastBase(
        RecipePart(
            "huevo-calabacin", "Revuelto de calabacín amarillo",
            listOf(EGG, "Calabacín amarillo", "Cebollín", OLIVE_OIL),
            listOf("Saltea el calabacín en dados con cebollín.", "Incorpora el huevo y remueve hasta que cuaje. $EGG_DONE"), 13, "Sartén",
        ), "Guayaba pera",
    ),
    BreakfastBase(
        RecipePart(
            "tortilla-queso", "Tortilla de queso y cebollín",
            listOf(EGG, CHEESE, "Cebollín", OLIVE_OIL),
            listOf("Bate el huevo con el cebollín y viértelo en el sartén.", "Agrega el queso rallado y dobla la tortilla. $EGG_DONE"), 10, "Sartén",
        ), "Kiwi firme",
    ),
    BreakfastBase(
        RecipePart(
            "huevo-berenjena", "Huevos con berenjena y pimentón",
            listOf(EGG, "Berenjena", "Pimentón", OLIVE_OIL),
            listOf("Cocina la berenjena en dados y el pimentón en tiras hasta que estén blandos.", "Incorpora el huevo batido. $EGG_DONE"), 17, "Sartén",
        ), "Ciruelas frescas",
    ),
    BreakfastBase(
        RecipePart(
            "huevo-pepino", "Huevo cocido con pepino y perejil",
            listOf(EGG, "Pepino cohombro", "Perejil", "Limón"),
            listOf(HARD_EGG, "Corta el pepino en medias lunas y sírvelo con el huevo, el perejil y el limón."), 13, "Olla",
        ), "Uchuvas",
    ),
    BreakfastBase(
        RecipePart(
            "pollo-cebollin", "Pollo desmechado al limón y cebollín",
            listOf(CHICKEN, "Limón", "Cebollín", WATER),
            listOf("Cuece el pollo en agua. $CHICKEN_DONE", "Desmecha el pollo y añade cebollín picado y limón."),
            22, "Olla",
        ),
        "Manzana verde",
        listOf(Starch.AREPA, Starch.POTATO),
    ),
    BreakfastBase(
        RecipePart(
            "bol-yogur", "Yogur griego natural",
            listOf("Yogur griego natural sin azúcar, de leche pasteurizada"),
            emptyList(),
            3, "Olla",
        ),
        "Arándanos frescos",
        listOf(Starch.OATS),
        "Deja entibiar la avena cocida y sírvela con el yogur y los arándanos enteros.",
    ),
    BreakfastBase(
        RecipePart(
            "queso-caliente", "Queso semigraso a la plancha",
            listOf(CHEESE),
            listOf("Corta el queso en láminas y caliéntalas en una plancha antiadherente."),
            6, "Plancha",
        ),
        "Guayaba pera",
        listOf(Starch.AREPA),
    ),
)

private val CookedMains = listOf(
    RecipePart(
        "pollo-limon-calabacin", "Pollo al limón con calabacín",
        listOf(CHICKEN, "Calabacín verde", "Limón", "Perejil", OLIVE_OIL),
        listOf("Corta el calabacín y cocínalo a la plancha. En una tabla aparte, corta el pollo.", CHICKEN_DONE, "Sirve con el calabacín, el limón y el perejil."), 21, "Plancha",
    ),
    RecipePart(
        "pollo-guisado-pimenton", "Pollo guisado con pimentón y champiñones",
        listOf(CHICKEN, "Pimentón", "Champiñones", "Cebolla cabezona", WATER, OLIVE_OIL),
        listOf("Dora la cebolla, el pimentón y los champiñones.", "Agrega el pollo y un poco de agua. $CHICKEN_DONE", "Sirve el guiso con las verduras y su salsa."), 27, "Olla",
    ),
    RecipePart(
        "pollo-horno-coliflor", "Pollo al horno con coliflor y perejil",
        listOf(CHICKEN, "Coliflor", "Perejil", "Limón", OLIVE_OIL),
        listOf("Precalienta el horno a 200 °C y separa la coliflor en ramilletes.", "Hornea la coliflor y el pollo en fuentes separadas. $CHICKEN_DONE", "Termina con limón y perejil."), 34, "Horno",
    ),
    RecipePart(
        "pollo-repollo", "Salteado de pollo con repollo y puerro",
        listOf(CHICKEN, "Repollo", "Cebolla puerro", OLIVE_OIL),
        listOf("Corta el repollo en tiras y el puerro en rodajas.", "Cocina el pollo por separado. $CHICKEN_DONE", "Saltea las verduras y mezcla con el pollo cocido al final."), 22, "Sartén",
    ),
    RecipePart(
        "tilapia-horno", "Tilapia al horno con brócoli y limón",
        listOf("Tilapia de origen comercial", "Brócoli", "Limón", OLIVE_OIL),
        listOf("Precalienta el horno a 200 °C. Separa el brócoli en ramilletes.", "Hornea la tilapia en una fuente aparte, con limón. $FISH_DONE", "Cocina el brócoli al vapor y sirve al lado."), 28, "Horno", hasFish = true,
    ),
    RecipePart(
        "tilapia-pimenton", "Tilapia a la plancha con pimentón y cebolla",
        listOf("Tilapia de origen comercial", "Pimentón", "Cebolla cabezona", "Limón", OLIVE_OIL),
        listOf("Saltea el pimentón y la cebolla en tiras y reserva.", "Cocina la tilapia a la plancha. $FISH_DONE", "Sirve las verduras sobre el pescado y añade limón."), 22, "Plancha", hasFish = true,
    ),
    RecipePart(
        "salmon-horno", "Salmón al horno con calabacín amarillo",
        listOf("Salmón de origen comercial", "Calabacín amarillo", "Perejil", "Limón", OLIVE_OIL),
        listOf("Precalienta el horno a 200 °C y corta el calabacín.", "Hornea el salmón y el calabacín en fuentes separadas. $FISH_DONE", "Sirve con perejil y limón."), 29, "Horno", hasFish = true,
    ),
    RecipePart(
        "trucha-plancha", "Trucha con ensalada de pepino y aguacate",
        listOf("Trucha de agua dulce de origen comercial", "Pepino cohombro", "Aguacate", "Limón", OLIVE_OIL),
        listOf("Corta el pepino y el aguacate y aderézalos con limón.", "En la plancha, cocina la trucha. $FISH_DONE", "Sirve el pescado junto a la ensalada."), 21, "Plancha", hasFish = true,
    ),
    RecipePart(
        "frittata-berenjena", "Frittata de berenjena y pimentón",
        listOf(EGG, "Berenjena", "Pimentón", "Cebolla cabezona", OLIVE_OIL),
        listOf("Saltea la berenjena, el pimentón y la cebolla.", "Mezcla con huevo batido y lleva a una fuente. Hornea a 180 °C. $EGG_DONE"), 28, "Horno",
    ),
    RecipePart(
        "tortilla-coliflor", "Tortilla de coliflor y champiñones",
        listOf(EGG, "Coliflor", "Champiñones", "Cebollín", OLIVE_OIL),
        listOf("Cocina la coliflor al vapor y saltea los champiñones con cebollín.", "Agrega las verduras al huevo batido y cocina en sartén. $EGG_DONE"), 22, "Sartén",
    ),
)

private val DinnerExtras = listOf(
    RecipePart(
        "calabacin-puerro-crema", "Crema de calabacín y puerro",
        listOf("Calabacín verde", "Cebolla puerro", WATER, OLIVE_OIL),
        listOf("Saltea el puerro y añade calabacín en trozos y agua.", "Cuece hasta que esté tierno y licúa la preparación."), 24, "Olla",
    ),
    RecipePart(
        "ahuyama-liviana", "Crema clarita de ahuyama con cebollín",
        listOf("Ahuyama", "Cebollín", WATER),
        listOf("Pela la ahuyama y cuécela con el cebollín.", "Licúa con el agua de cocción y ajusta con más agua hasta obtener una crema clarita."), 24, "Olla",
    ),
    RecipePart(
        "coliflor-crema", "Crema de coliflor con cebolla dorada",
        listOf("Coliflor", "Cebolla cabezona", WATER, OLIVE_OIL),
        listOf("Dora la cebolla, añade coliflor y cubre con agua.", "Cocina hasta que esté tierna y licúa."), 27, "Olla",
    ),
    RecipePart(
        "brocoli-amarillo-crema", "Crema de brócoli y calabacín amarillo",
        listOf("Brócoli", "Calabacín amarillo", "Perejil", WATER),
        listOf("Hierve las verduras cortadas hasta que estén tiernas.", "Licúa, vuelve a calentar y termina con perejil."), 24, "Olla",
    ),
    RecipePart(
        "champinones-crema", "Crema natural de champiñones y puerro",
        listOf("Champiñones", "Cebolla puerro", WATER, OLIVE_OIL),
        listOf("Saltea los champiñones con el puerro.", "Cubre con agua, deja cocer y licúa hasta obtener una crema."), 25, "Olla",
    ),
    RecipePart(
        "salteado-pollo-calabacin-amarillo", "Pollo salteado con calabacín amarillo y puerro",
        listOf(CHICKEN, "Calabacín amarillo", "Cebolla puerro", "Limón", OLIVE_OIL),
        listOf("Saltea el calabacín con el puerro. Corta el pollo en otra tabla.", CHICKEN_DONE, "Mezcla con las verduras y termina con limón."), 23, "Sartén",
    ),
    RecipePart(
        "huevo-berenjena-queso-horno", "Berenjena rellena de huevo y queso",
        listOf("Berenjena", EGG, CHEESE, "Cebollín", OLIVE_OIL),
        listOf("Asa la berenjena por mitades a 190 °C hasta que esté blanda.", "Rellena con huevo batido, cebollín y queso, y devuelve al horno. $EGG_DONE"), 38, "Horno",
    ),
)

private data class SnackFruit(val id: String, val label: String, val step: String)

private val MorningFruits = listOf(
    SnackFruit("papaya", "papaya pintona", "Pela la papaya, retira las semillas y córtala en cubos."),
    SnackFruit("mango", "mango biche", "Pela el mango biche y córtalo en bastones."),
    SnackFruit("guayaba", "guayaba pera pintona", "Corta la guayaba pera pintona en cuartos."),
    SnackFruit("ciruela", "ciruelas frescas pintonas", "Parte las ciruelas frescas pintonas y retira el hueso."),
)

private val AfternoonFruits = listOf(
    SnackFruit("pera", "pera verde", "Corta la pera verde en gajos."),
    SnackFruit("manzana", "manzana verde", "Corta la manzana verde en láminas."),
    SnackFruit("fresas", "fresas", "Retira las hojas de las fresas y pártelas a la mitad."),
    SnackFruit("moras", "moras", "Sirve las moras enteras con el yogur."),
    SnackFruit("kiwi", "kiwi firme", "Pela el kiwi firme y córtalo en rodajas."),
    SnackFruit("uchuvas", "uchuvas", "Retira el capacho y sirve las uchuvas enteras."),
    SnackFruit("arandanos", "arándanos frescos", "Sirve los arándanos enteros con el yogur."),
    SnackFruit("mandarina", "mandarina", "Pela la mandarina y separa los gajos."),
)

private val Yogurts = listOf(
    "griego" to "Yogur griego natural sin azúcar, de leche pasteurizada",
    "descremado" to "Yogur descremado natural sin azúcar, de leche pasteurizada",
)

private val Nuts = listOf(
    "almendras" to "Almendras naturales",
    "nueces" to "Nueces naturales",
    "avellanas" to "Avellanas naturales",
)

private fun breakfastIdeas(): List<MealIdea> = BreakfastBases.flatMap { base ->
    base.starches.map { side ->
        val main = base.main
        MealIdea(
            "desayuno-${main.id}-${side.id}", MealMoment.BREAKFAST,
            "${main.title} con ${side.ingredient.lowercase()} y ${base.fruit.lowercase()}",
            main.ingredients + listOf(side.ingredient, base.fruit, WATER),
            listOf(WASH) + main.steps + side.method + base.servingStep,
            main.minutes + side.minutes, main.method, BREAKFAST_PLAN, family = main.id,
        )
    }
}

private fun lunchIdeas(): List<MealIdea> = CookedMains.flatMap { main ->
    listOf(Starch.BROWN_RICE, Starch.POTATO, Starch.AREPA).map { side ->
        MealIdea(
            "almuerzo-${main.id}-${side.id}", MealMoment.LUNCH,
            "${main.title} y ${side.ingredient.lowercase()}",
            (main.ingredients + listOf(side.ingredient, WATER)).distinct(),
            listOf(WASH) + main.steps + side.method,
            main.minutes + side.minutes, main.method, LUNCH_PLAN, hasFish = main.hasFish, family = main.id,
        )
    }
}

private fun dinnerIdeas(): List<MealIdea> = (CookedMains + DinnerExtras).map { main ->
    val guidance = if ("crema" in main.title.lowercase()) SOUP_PLAN else DINNER_PLAN
    MealIdea(
        "cena-${main.id}", MealMoment.DINNER, main.title,
        (main.ingredients + WATER).distinct(),
        listOf(WASH) + main.steps,
        main.minutes, main.method, guidance, hasFish = main.hasFish,
    )
}

private fun morningIdeas(): List<MealIdea> = MorningFruits.map { fruit ->
    MealIdea(
        "nueves-${fruit.id}-queso", MealMoment.MORNING_SNACK, "Queso semigraso con ${fruit.label}",
        listOf(CHEESE, fruit.label.replaceFirstChar { it.uppercase() }),
        listOf(WASH, fruit.step, "Sirve la fruta junto al queso cortado."),
        6, "Sin cocción", MORNING_PLAN,
    )
}

private fun afternoonIdeas(): List<MealIdea> = Yogurts.flatMap { (key, yogurt) ->
    val label = if (key == "griego") "Yogur griego" else "Yogur descremado"
    val fruitIdeas = AfternoonFruits.map { fruit ->
        MealIdea(
            "onces-$key-${fruit.id}", MealMoment.AFTERNOON_SNACK, "$label con ${fruit.label}",
            listOf(yogurt, fruit.label.replaceFirstChar { it.uppercase() }, WATER),
            listOf(WASH, fruit.step, "Sirve el yogur con la fruta sin licuar."),
            5, "Sin cocción", FRUIT_AFTERNOON_PLAN, family = fruit.id,
        )
    }
    val nutIdeas = Nuts.map { (id, name) ->
        MealIdea(
            "onces-$key-$id", MealMoment.AFTERNOON_SNACK, "$label con ${name.lowercase()}",
            listOf(yogurt, "$name (30 g)", WATER),
            listOf("Sirve el yogur natural frío.", "Añade los frutos secos enteros o picados al momento de comer."),
            4, "Sin cocción", NUT_AFTERNOON_PLAN, family = id,
        )
    }
    fruitIdeas + nutIdeas
}

internal val MenuIdeas: List<MealIdea> = breakfastIdeas() + morningIdeas() + lunchIdeas() + afternoonIdeas() + dinnerIdeas()

private val IngredientWords = Regex("[a-z]+")
private val Marks = Regex("\\p{M}+")
private val SearchStopWords = setOf(
    "tengo", "hay", "quiero", "busco", "algo", "para", "de", "del", "con", "en", "y", "o", "la", "el", "los", "las",
    "un", "una", "unas", "unos", "mi", "casa", "hoy", "comer", "recetas", "receta", "desayunar", "almorzar", "cenar",
)

private fun searchWords(value: String): List<String> {
    val spelling = Normalizer.normalize(value, Normalizer.Form.NFD)
        .replace(Marks, "")
        .lowercase(Locale.ROOT)
    return IngredientWords.findAll(spelling).map { it.value }.toList()
}

private fun ingredientMatches(word: String, ingredientWord: String): Boolean =
    word == ingredientWord ||
        (word.length >= 3 && (ingredientWord == "${word}s" || ingredientWord == "${word}es")) ||
        (ingredientWord.length >= 3 && (word == "${ingredientWord}s" || word == "${ingredientWord}es"))

internal fun recipeOptions(moment: MealMoment, ingredientQuery: String): List<MealIdea> {
    val search = searchWords(ingredientQuery).filterNot { it in SearchStopWords }.distinct()
    val families = MenuIdeas.filter { idea ->
        if (idea.moment != moment) return@filter false
        val available = idea.ingredients.flatMap(::searchWords)
        search.all { word -> available.any { ingredientMatches(word, it) } }
    }.groupBy { it.family }.values
    val rounds = families.maxOfOrNull { it.size } ?: 0
    return (0 until rounds).flatMap { index -> families.mapNotNull { it.getOrNull(index) } }
}
