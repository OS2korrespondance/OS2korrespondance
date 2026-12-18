package dk.digitalidentity.medcommailbox.util;

import org.apache.commons.lang3.StringUtils;

public final class YdernummerUtil {

    private static final int CANONICAL_LENGTH = 6;

    private YdernummerUtil() {
    }

    /**
     * Normaliserer et ydernummer til den kanoniske danske form: 6 cifre med
     * foranstillede nuller. Dermed sammenlignes og vises fx SF0830-svarets
     * "12345" og modtagerlistens "012345" ens på tværs af modtagerliste, SOR
     * og CPR-opslag.
     *
     * Ikke-numeriske værdier returneres uændret (blot trimmet), så andre
     * identifikationstyper end ydernummer ikke påvirkes.
     */
    public static String normalize(final String ydernummer) {
        if (ydernummer == null) {
            return null;
        }
        final String trimmed = ydernummer.trim();
        if (!StringUtils.isNumeric(trimmed)) {
            return trimmed;
        }
        final String stripped = StringUtils.stripStart(trimmed, "0");
        return StringUtils.leftPad(stripped, CANONICAL_LENGTH, '0');
    }
}
