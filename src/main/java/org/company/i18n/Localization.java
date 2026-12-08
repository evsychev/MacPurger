package org.company.i18n;

import org.apache.commons.io.FileUtils;

import java.text.NumberFormat;
import java.util.List;
import java.util.Locale;
import java.util.ResourceBundle;

public final class Localization {
    public static final List<String> LANGUAGES = List.of(
        "en", "zh", "hi", "es", "ar", "fr", "bn", "pt", "id", "ur",
        "ru", "de", "ja", "pcm", "arz", "mr", "vi", "te", "ha", "tr");

    private record Unit(long bytes, String symbol) {}
    private static final List<Unit> UNITS = List.of(
        new Unit(FileUtils.ONE_EB, "EiB"), new Unit(FileUtils.ONE_PB, "PiB"),
        new Unit(FileUtils.ONE_TB, "TiB"), new Unit(FileUtils.ONE_GB, "GiB"),
        new Unit(FileUtils.ONE_MB, "MiB"), new Unit(FileUtils.ONE_KB, "KiB"));

    private final ResourceBundle messages;
    private final NumberFormat number;

    public Localization(String language) {
        Locale locale = Locale.forLanguageTag(language);
        messages = ResourceBundle.getBundle("ui.Messages", locale, Localization.class.getModule());
        number = NumberFormat.getNumberInstance(locale);
        number.setMaximumFractionDigits(1);
    }

    public static String supportedLanguage(Locale locale) {
        String language = locale.getLanguage();
        return LANGUAGES.contains(language) ? language : "en";
    }

    public ResourceBundle messages() {
        return messages;
    }

    public String text(String key) {
        return messages.getString(key);
    }

    public String count(long value) {
        return number.format(value);
    }

    public String size(long bytes) {
        for (Unit unit : UNITS) {
            if (bytes >= unit.bytes()) {
                return number.format((double) bytes / unit.bytes()) + " " + unit.symbol();
            }
        }
        return count(bytes) + " B";
    }
}
