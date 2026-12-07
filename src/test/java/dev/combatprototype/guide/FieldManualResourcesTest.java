package dev.combatprototype.guide;

import static java.util.Map.entry;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.JarURLConnection;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.jar.JarEntry;
import java.util.regex.Pattern;
import javax.imageio.ImageIO;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.Test;

class FieldManualResourcesTest {
    private static final String BOOK_ID = "combatprototype:field_manual";
    private static final String BOOK_JSON = "data/combatprototype/patchouli_books/field_manual/book.json";
    private static final String BOOK_ASSETS = "assets/combatprototype/patchouli_books/field_manual";
    private static final List<String> LOCALES = List.of("en_us", "zh_cn");

    private static final Map<String, Integer> LEGACY_SPREADS = Map.ofEntries(
            entry("adversity", 3), entry("axe", 2), entry("basics", 4), entry("crossbow", 2),
            entry("dimension", 2), entry("domains", 2), entry("flash", 2), entry("footwork", 2),
            entry("great_slash", 2), entry("parry", 2), entry("punch", 2), entry("pve_0", 2),
            entry("pve_1", 3), entry("pve_2", 3), entry("pve_3", 5), entry("susanoo", 2),
            entry("throw", 3), entry("time_stop", 3));
    private static final Set<String> LEGACY_CATEGORIES = Set.of(
            "controls", "defense", "derived", "fist", "gear", "pve", "sword");
    private static final Set<String> MOD_KEYBINDS = Set.of(
            "key.combatprototype.derived_modifier", "key.combatprototype.target_lock");
    private static final Set<String> VANILLA_KEYBINDS = Set.of(
            "key.advancements", "key.attack", "key.back", "key.chat", "key.command", "key.drop", "key.forward",
            "key.fullscreen", "key.hotbar.1", "key.hotbar.2", "key.hotbar.3", "key.hotbar.4", "key.hotbar.5",
            "key.hotbar.6", "key.hotbar.7", "key.hotbar.8", "key.hotbar.9", "key.inventory", "key.jump", "key.left",
            "key.loadToolbarActivator", "key.pickItem", "key.playerlist", "key.right", "key.saveToolbarActivator",
            "key.screenshot", "key.smoothCamera", "key.sneak", "key.socialInteractions", "key.spectatorOutlines",
            "key.sprint", "key.swapOffhand", "key.togglePerspective", "key.use");
    private static final Set<String> BASIC_KEYBINDS = Set.of(
            "key.attack", "key.use", "key.back", "key.sneak", "key.combatprototype.derived_modifier");
    private static final Pattern RICH_TEXT_REFERENCE = Pattern.compile("\\$\\(([lk]):([^)]*)(\\)|$)");

    @Test
    void packagedBookRetainsItsIdentityAndLocalizedMetadata() throws IOException {
        assertEquals(BOOK_ID, FieldManual.ID.toString());
        JsonObject book = readJson(BOOK_JSON);
        assertEquals(JsonParser.parseString("true"), book.get("use_resource_pack"), BOOK_JSON);
        assertNotNull(book.get("version"), BOOK_JSON + " is missing the book version");
        int version = assertDoesNotThrow(() -> Integer.parseInt(book.get("version").getAsString()),
                BOOK_JSON + " must use a Patchouli integer version");
        assertTrue(version >= 1, "Book version predates the shipped manual");

        for (String locale : LOCALES) {
            String langPath = "assets/combatprototype_ui/lang/" + locale + ".json";
            JsonObject lang = readJson(langPath);
            for (String field : List.of("name", "subtitle", "landing_text")) {
                requiredText(lang, requiredText(book, field, BOOK_JSON), langPath);
            }
        }
    }

    @Test
    void replacementRecipeRequiresPatchouliAndProducesTheSameManual() throws IOException {
        JsonObject recipe = readJson("data/combatprototype/recipe/field_manual.json");
        assertEquals(JsonParser.parseString("""
                [{"type":"neoforge:mod_loaded","modid":"patchouli"}]
                """), recipe.get("neoforge:conditions"));
        assertEquals("minecraft:crafting_shapeless", recipe.get("type").getAsString());
        assertEquals(JsonParser.parseString("""
                [{"item":"minecraft:writable_book"}]
                """), recipe.get("ingredients"));
        JsonObject result = recipe.getAsJsonObject("result");
        assertEquals("patchouli:guide_book", result.get("id").getAsString());
        assertEquals(JsonParser.parseString("1"), result.get("count"));
        assertEquals(BOOK_ID, result.getAsJsonObject("components").get("patchouli:book").getAsString());
    }

    @Test
    void localizedEntriesKeepLegacyIdsAndResolveTheirReferences() throws IOException, URISyntaxException {
        List<String> files = packagedBookFiles();
        Set<String> englishEntries = content(files, "en_us", "entries").keySet();
        Set<String> englishCategories = content(files, "en_us", "categories").keySet();
        for (String locale : LOCALES) {
            Map<String, JsonObject> categories = content(files, locale, "categories");
            Map<String, JsonObject> entries = content(files, locale, "entries");
            assertEquals(englishEntries, entries.keySet(), locale + " entry IDs");
            assertEquals(englishCategories, categories.keySet(), locale + " category IDs");
            assertLegacyIds(entries, LEGACY_SPREADS.keySet(), locale);
            assertLegacyIds(categories, LEGACY_CATEGORIES, locale);

            String langPath = "assets/combatprototype/lang/" + locale + ".json";
            JsonObject modLang = readJson(langPath);
            Set<String> seenKeybinds = new HashSet<>();
            for (var category : categories.entrySet()) {
                String where = locale + " category " + category.getKey();
                JsonObject data = category.getValue();
                requiredText(data, "name", where);
                checkIcon(requiredText(data, "icon", where), where);
                if (data.has("parent")) {
                    String parent = bookId(requiredText(data, "parent", where), where);
                    assertTrue(categories.containsKey(parent), where + " has unknown parent " + parent);
                }
                if (data.has("description")) {
                    checkText(data.get("description").getAsString(), where, entries, categories,
                            modLang, seenKeybinds);
                }
            }

            for (var entry : entries.entrySet()) {
                String where = locale + " entry " + entry.getKey();
                JsonObject data = entry.getValue();
                requiredText(data, "name", where);
                checkIcon(requiredText(data, "icon", where), where);
                String category = bookId(requiredText(data, "category", where), where);
                assertTrue(categories.containsKey(category), where + " has unknown category " + category);
                JsonArray pages = data.getAsJsonArray("pages");
                assertNotNull(pages, where + " has no pages");
                assertTrue(!pages.isEmpty(), where + " has no pages");
                int minimumSpreads = LEGACY_SPREADS.getOrDefault(entry.getKey().substring("combatprototype:".length()), 1);
                if (minimumSpreads > 1) {
                    long visiblePages = pages.asList().stream().filter(page -> !page.isJsonObject()
                            || (!page.getAsJsonObject().has("flag") && !page.getAsJsonObject().has("advancement"))).count();
                    long spreads = Math.ceilDiv(visiblePages, 2);
                    assertTrue(spreads >= minimumSpreads, where + " has " + spreads
                            + " unconditional spreads, but old bookmarks need " + minimumSpreads);
                }
                for (int i = 0; i < pages.size(); i++) {
                    String pageAt = where + " page " + (i + 1);
                    JsonElement page = pages.get(i);
                    if (page.isJsonPrimitive()) {
                        checkText(page.getAsString(), pageAt, entries, categories, modLang, seenKeybinds);
                        continue;
                    }
                    JsonObject pageData = page.getAsJsonObject();
                    String type = requiredText(pageData, "type", pageAt);
                    if (type.equals("text") || type.equals("patchouli:text")) {
                        requiredText(pageData, "text", pageAt);
                    }
                    if (type.equals("image") || type.equals("patchouli:image")) {
                        JsonArray images = pageData.getAsJsonArray("images");
                        assertNotNull(images, pageAt + " has no images");
                        assertTrue(!images.isEmpty(), pageAt + " has no images");
                        for (JsonElement image : images) {
                            checkTexture(resourceId(image.getAsString(), pageAt), pageAt);
                        }
                    }
                    if (pageData.has("text")) {
                        checkText(pageData.get("text").getAsString(), pageAt, entries, categories,
                                modLang, seenKeybinds);
                    }
                }
            }
            assertTrue(seenKeybinds.containsAll(BASIC_KEYBINDS), locale + " is missing a basic keybind. Found " + seenKeybinds);
        }
    }

    private static void checkText(String text, String where, Map<String, JsonObject> entries,
                                  Map<String, JsonObject> categories, JsonObject modLang, Set<String> seenKeybinds) {
        var matcher = RICH_TEXT_REFERENCE.matcher(text);
        while (matcher.find()) {
            String target = matcher.group(2);
            assertEquals(")", matcher.group(3), where + " has an unterminated macro: " + target);
            if (matcher.group(1).equals("l")) {
                checkLink(target, where, entries, categories);
                continue;
            }
            String key = target.startsWith("key.") ? target : "key." + target;
            if (key.startsWith("key.combatprototype.")) {
                assertTrue(MOD_KEYBINDS.contains(key), where + " has unknown CombatPrototype keybind " + key);
                requiredText(modLang, key, where);
            } else {
                assertTrue(VANILLA_KEYBINDS.contains(key), where + " has unknown Minecraft 1.21.1 keybind " + key);
            }
            seenKeybinds.add(key);
        }
    }

    private static void checkLink(String target, String where, Map<String, JsonObject> entries,
                                  Map<String, JsonObject> categories) {
        if (target.startsWith("https:") || target.startsWith("http:")) {
            URI url = assertDoesNotThrow(() -> URI.create(target), where + " has invalid URL " + target);
            assertNotNull(url.getHost(), where + " has invalid URL " + target);
            return;
        }
        String[] parts = target.split("#", 2);
        String id = bookId(parts[0], where);
        JsonObject entry = entries.get(id);
        if (parts.length == 1) {
            assertTrue(entry != null || categories.containsKey(id), where + " has broken link " + target);
            return;
        }
        assertNotNull(entry, where + " has an anchor link to an unknown entry: " + target);
        boolean found = entry.getAsJsonArray("pages").asList().stream()
                .filter(JsonElement::isJsonObject)
                .map(JsonElement::getAsJsonObject)
                .anyMatch(page -> page.has("anchor") && parts[1].equals(page.get("anchor").getAsString()));
        assertTrue(found, where + " has broken anchor link " + target);
    }

    private static void checkIcon(String icon, String where) throws IOException {
        ResourceLocation id = resourceId(icon, where);
        if (icon.endsWith(".png")) {
            checkTexture(id, where);
        } else if (id.getNamespace().equals("minecraft")) {
            String fieldName = id.getPath().toUpperCase(Locale.ROOT);
            var item = assertDoesNotThrow(() -> Items.class.getField(fieldName), where + " has unknown vanilla icon " + id);
            assertEquals(Item.class, item.getType(), where + " has invalid vanilla icon " + id);
            assertTrue(!id.getPath().equals("air"), where + " has an empty icon");
        } else {
            resource("assets/" + id.getNamespace() + "/models/item/" + id.getPath() + ".json");
        }
    }

    private static void checkTexture(ResourceLocation image, String where) throws IOException {
        String path = "assets/" + image.getNamespace() + "/" + image.getPath();
        try (var input = resource(path).openStream()) {
            assertNotNull(ImageIO.read(input), where + " references an unreadable image " + image);
        }
    }

    private static String bookId(String id, String where) {
        return resourceId(id.contains(":") ? id : "combatprototype:" + id, where).toString();
    }

    private static ResourceLocation resourceId(String value, String where) {
        ResourceLocation id = ResourceLocation.tryParse(value);
        assertNotNull(id, where + " has invalid resource ID " + value);
        assertTrue(!id.getPath().isEmpty(), where + " has empty resource path " + value);
        return id;
    }

    private static void assertLegacyIds(Map<String, JsonObject> content, Set<String> oldIds, String locale) {
        for (String id : oldIds) {
            assertTrue(content.containsKey("combatprototype:" + id), locale + " is missing legacy ID " + id);
        }
    }

    private static Map<String, JsonObject> content(List<String> files, String locale, String folder) throws IOException {
        String prefix = BOOK_ASSETS + "/" + locale + "/" + folder + "/";
        Map<String, JsonObject> content = new TreeMap<>();
        for (String file : files) {
            if (file.startsWith(prefix) && file.endsWith(".json")) {
                String path = file.substring(prefix.length(), file.length() - ".json".length());
                assertTrue(path.matches("[a-z0-9/._-]+"), "Invalid Patchouli resource path " + file);
                content.put("combatprototype:" + path, readJson(file));
            }
        }
        return content;
    }

    private static List<String> packagedBookFiles() throws IOException, URISyntaxException {
        URL book = resource(BOOK_JSON);
        if (book.openConnection() instanceof JarURLConnection archive) {
            archive.setUseCaches(false);
            try (var jar = archive.getJarFile()) {
                return jar.stream().filter(entry -> !entry.isDirectory()).map(JarEntry::getName)
                        .filter(name -> name.startsWith(BOOK_ASSETS + "/")).toList();
            }
        }
        Path root = Path.of(book.toURI());
        for (int i = 0; i < Path.of(BOOK_JSON).getNameCount(); i++) {
            root = root.getParent();
        }
        Path resourceRoot = root;
        try (var files = Files.walk(resourceRoot.resolve(BOOK_ASSETS))) {
            return files.filter(Files::isRegularFile).map(resourceRoot::relativize)
                    .map(path -> path.toString().replace('\\', '/')).toList();
        }
    }

    private static JsonObject readJson(String path) throws IOException {
        try (var reader = new InputStreamReader(resource(path).openStream(), StandardCharsets.UTF_8.newDecoder())) {
            return JsonParser.parseReader(reader).getAsJsonObject();
        }
    }

    private static URL resource(String path) {
        URL url = FieldManualResourcesTest.class.getResource("/" + path);
        assertNotNull(url, "Missing classpath resource " + path);
        return url;
    }

    private static String requiredText(JsonObject json, String field, String where) {
        JsonElement value = json.get(field);
        assertNotNull(value, where + " is missing " + field);
        assertTrue(value.isJsonPrimitive() && value.getAsJsonPrimitive().isString(), where + " has invalid " + field);
        String text = value.getAsString();
        assertTrue(!text.isBlank(), where + " has blank " + field);
        return text;
    }
}
