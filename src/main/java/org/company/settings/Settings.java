package org.company.settings;

import lombok.With;
import org.apache.commons.lang3.Validate;
import org.company.i18n.Localization;

import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Set;

@With
public record Settings(String language, boolean dark, int days, List<Path> folders, Set<Path> ignored) {
    public static final int MIN_DAYS = 1;
    public static final int MAX_DAYS = 3650;
    static final int DEFAULT_DAYS = 30;

    public Settings {
        Validate.inclusiveBetween(MIN_DAYS, MAX_DAYS, days, "Invalid minimum age in days: %d", days);
        language = Localization.supportedLanguage(Locale.forLanguageTag(language));
        folders = List.copyOf(folders);
        ignored = Set.copyOf(ignored);
    }
}
