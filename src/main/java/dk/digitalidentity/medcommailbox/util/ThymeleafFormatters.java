package dk.digitalidentity.medcommailbox.util;

import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.apache.commons.io.FileUtils;
import org.springframework.util.StringUtils;

import dk.digitalidentity.medcommailbox.model.entity.Mail;
import dk.digitalidentity.medcommailbox.model.entity.MailPayload;

public class ThymeleafFormatters {

    private static final DateTimeFormatter SIGNATURE_TIME = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");

    /** Afvisningsgrunden er modpartens tekst og vises som tekst; OIOXML's fritekst kommer som HTML. */
    public static String afvisningsgrund(String reason) {
        return reason == null ? null : reason.replace("<br/>", "\n").replace("&nbsp;", " ").replaceAll("<[^>]*>", "");
    }

    /** Linket kommer fra modparten; kun http(s) må blive klikbart, ikke fx javascript: eller file:. */
    public static String linkUrl(String url) {
        if (url == null) {
            return null;
        }
        String trimmed = url.strip();
        String lower = trimmed.toLowerCase(Locale.ROOT);
        return lower.startsWith("https://") || lower.startsWith("http://") ? trimmed : null;
    }

    public static String readableFileSize(long size) {
        return FileUtils.byteCountToDisplaySize(size);
    }

    public static String signature(MailPayload payload) {
        String tid = payload.getSentAt() == null ? null
                : (payload.isAttachment() ? "vedhæftet " : "skrevet ") + payload.getSentAt().format(SIGNATURE_TIME);
        return signature(payload.getAuthorName(), payload.getAuthorRoleDisplayName(), payload.getAuthorPhone(),
                payload.getAuthorOrganisation(), tid);
    }

    /** Beskeder fra før afsnittene blev gemt har kun forfatteren på selve beskeden. */
    public static String signature(Mail mail) {
        int latest = mail.getLatestTextPayloadIndex();
        return latest >= 0
                ? signature(mail.getPayloads().get(latest))
                : signature(mail.getAuthorName(), mail.getAuthorRoleDisplayName(), mail.getAuthorPhone(), null, null);
    }

    private static String signature(String name, String role, String phone, String organisation, String tid) {
        return Stream.of(name, role, StringUtils.hasText(phone) ? "tlf. " + phone : null, organisation, tid)
                .filter(StringUtils::hasText)
                .collect(Collectors.joining(" — "));
    }

}
