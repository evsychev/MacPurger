package org.company.i18n;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.PropertyResourceBundle;

import static org.junit.jupiter.api.Assertions.*;

class LocalizationTest {
    @Test
    void everySupportedLanguageProvidesEveryInterfaceMessage() throws IOException {
        var defaults = bundle("Messages");
        for (String code : Localization.LANGUAGES) {
            var translation = bundle("Messages_" + code);
            assertEquals(defaults.keySet(), translation.keySet(), code);
            var language = new Localization(code);
            assertEquals(code, language.messages().getLocale().getLanguage());
            for (String key : defaults.keySet()) {
                assertFalse(translation.getString(key).isBlank(), () -> code + "." + key);
                assertEquals(translation.getString(key), language.text(key));
            }
        }
    }

    private static PropertyResourceBundle bundle(String name) throws IOException {
        String path = "/ui/" + name + ".properties";
        try (var input = Objects.requireNonNull(Localization.class.getResourceAsStream(path), path)) {
            return new PropertyResourceBundle(new InputStreamReader(input, StandardCharsets.UTF_8));
        }
    }
}
