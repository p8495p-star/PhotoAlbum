package ru.mailcloud.web;

import androidx.exifinterface.media.ExifInterface;
import com.drew.imaging.ImageMetadataReader;
import com.drew.imaging.quicktime.QuickTimeMetadataReader;
import com.drew.metadata.Directory;
import com.drew.metadata.Metadata;
import com.drew.metadata.Tag;
import com.drew.metadata.mov.metadata.QuickTimeMetadataDirectory;
import java.io.ByteArrayInputStream;
import java.util.Arrays;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Finds the most useful media date without modifying the original cloud file. */
final class MediaDateResolver {
    private static final long EARLIEST = -2208988800000L;
    private static final long LATEST = System.currentTimeMillis() + 366L * 86400000L;

    private static final Pattern XMP_ATTRIBUTE = Pattern.compile(
            "(?:xmp:CreateDate|photoshop:DateCreated|exif:DateTimeOriginal|xmp:ModifyDate)\\s*=\\s*[\\\"']([^\\\"']+)[\\\"']",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern XMP_ELEMENT = Pattern.compile(
            "<(?:[A-Za-z0-9_]+:)?(?:CreateDate|DateCreated|DateTimeOriginal|ModifyDate)\\b[^>]*>\\s*([^<]+)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern PIXEL = Pattern.compile(
            "(?i)^PXL_(\\d{4})(\\d{2})(\\d{2})_(\\d{2})(\\d{2})(\\d{2})(\\d{0,3})");
    private static final Pattern CAMERA_COMPACT = Pattern.compile(
            "(?i)(?:^|[^A-Z0-9])(?:IMG|VID|MOV|DSC|CAM|DCIM|PHOTO|VIDEO)(\\d{4})(\\d{2})(\\d{2})(\\d{2})(\\d{2})(\\d{2})(?:[^0-9]|$)");
    private static final Pattern CAMERA = Pattern.compile(
            "(?i)(?:^|[^A-Z0-9])(?:IMG|VID|MOV|DSC|CAM|DCIM|PHOTO|VIDEO)[_-](\\d{4})(\\d{2})(\\d{2})[_-](\\d{2})(\\d{2})(\\d{2})(\\d{0,3})(?:[^0-9]|$)");
    private static final Pattern VIDEO_DOTTED_DATE = Pattern.compile(
            "(?i)(?:^|[^0-9])(\\d{4})-(\\d{2})-(\\d{2})[ _T](\\d{2})[.:-](\\d{2})[.:-](\\d{2})(?:[^0-9]|$)");
    private static final Pattern SCREENSHOT = Pattern.compile(
            "(?i)Screenshot[_-](\\d{4})-(\\d{2})-(\\d{2})[-_](\\d{2})[-_](\\d{2})[-_](\\d{2})");
    private static final Pattern SCREENSHOT_COMPACT = Pattern.compile(
            "(?i)Screenshot[_-](\\d{4})(\\d{2})(\\d{2})[-_](\\d{2})(\\d{2})(\\d{2})");
    private static final Pattern WHATSAPP = Pattern.compile(
            "(?i)(?:IMG|VID)[_-](\\d{4})(\\d{2})(\\d{2})-WA\\d+");
    private static final Pattern WHATSAPP_LONG = Pattern.compile(
            "(?i)WhatsApp\\s+(?:Image|Video)\\s+(\\d{4})-(\\d{2})-(\\d{2})(?:\\s+at\\s+(\\d{1,2})\\.(\\d{2})\\.(\\d{2})\\s*(AM|PM)?)?");
    private static final Pattern GENERIC = Pattern.compile(
            "(?:^|[^0-9])(\\d{4})(\\d{2})(\\d{2})[_-](\\d{2})(\\d{2})(\\d{2})(?:[^0-9]|$)");
    private static final Pattern EPOCH = Pattern.compile(
            "(?i)(?:IMG|VID|PHOTO|VIDEO)[_-](\\d{10}|\\d{13})(?:[^0-9]|$)");

    static final class DateInfo {
        final long timestamp;
        final String source;
        DateInfo(long timestamp, String source) {
            this.timestamp = valid(timestamp) ? timestamp : 0L;
            this.source = source == null || source.isEmpty() ? "NONE" : source;
        }
    }

    private MediaDateResolver() { }

    static DateInfo fromImage(byte[] bytes) {
        if (bytes == null || bytes.length == 0) return null;
        try {
            ExifInterface exif = new ExifInterface(new ByteArrayInputStream(bytes));
            long time = parseExif(exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL),
                    exif.getAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL));
            if (time > 0L) return new DateInfo(time, "EXIF_ORIGINAL");

            byte[] xmp = exif.getAttributeBytes(ExifInterface.TAG_XMP);
            DateInfo xmpDate = fromXmp(xmp);
            if (xmpDate != null) return xmpDate;

            DateInfo iptc = fromIptc(bytes);
            if (iptc != null) return iptc;

            time = parseExif(exif.getAttribute(ExifInterface.TAG_DATETIME_DIGITIZED),
                    exif.getAttribute(ExifInterface.TAG_OFFSET_TIME_DIGITIZED));
            if (time > 0L) return new DateInfo(time, "EXIF_DIGITIZED");

            time = parseExif(exif.getAttribute(ExifInterface.TAG_DATETIME),
                    exif.getAttribute(ExifInterface.TAG_OFFSET_TIME));
            if (time > 0L) return new DateInfo(time, "EXIF_DATETIME");
        } catch (Exception ignored) {
            // A bounded range may omit trailing image data. Try independent parsers.
        }
        return fromIptc(bytes);
    }

    static final class ScreenshotInspection {
        final Boolean screenshot;
        final String errorCode;
        final String errorMessage;

        ScreenshotInspection(Boolean screenshot, String errorCode, String errorMessage) {
            this.screenshot = screenshot;
            this.errorCode = errorCode;
            this.errorMessage = errorMessage;
        }

        boolean isReadable() {
            return screenshot != null;
        }
    }

    /**
     * Returns a readable classification (true or false), or a diagnostic code
     * explaining why EXIF/XMP could not be inspected.
     */
    static ScreenshotInspection inspectScreenshotImage(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return new ScreenshotInspection(null, "EMPTY_METADATA_DATA",
                    "Сервер вернул пустой диапазон данных изображения.");
        }
        try {
            ExifInterface exif = new ExifInterface(new ByteArrayInputStream(bytes));
            boolean screenshot = MediaSearchFilters.isScreenshotMetadata(
                    exif.getAttribute(ExifInterface.TAG_USER_COMMENT),
                    exif.getAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION),
                    exif.getAttributeBytes(ExifInterface.TAG_XMP));
            return new ScreenshotInspection(screenshot, null, null);
        } catch (UnsupportedOperationException unsupported) {
            return new ScreenshotInspection(null, "EXIF_UNSUPPORTED",
                    unsupported.getClass().getSimpleName() + ": " + safeMessage(unsupported));
        } catch (Exception unreadable) {
            return new ScreenshotInspection(null, "EXIF_PARSE_FAILED",
                    unreadable.getClass().getSimpleName() + ": " + safeMessage(unreadable));
        }
    }

    static Boolean isScreenshotImage(byte[] bytes) {
        return inspectScreenshotImage(bytes).screenshot;
    }

    private static String safeMessage(Throwable error) {
        String message = error.getMessage();
        return message == null || message.trim().isEmpty()
                ? "Причина не указана." : message.replace('\n', ' ').replace('\r', ' ');
    }

    /**
     * Uses local filename and already indexed WebDAV timestamps when a metadata
     * reader cannot provide a date. A null result means no trustworthy fallback
     * exists and the caller should keep the metadata retry marker.
     */
    static DateInfo fromAvailableFallback(String filename, long createdAt, long modifiedAt) {
        DateInfo info = fromFilename(filename);
        if (info != null) return info;
        if (createdAt > 0L) return new DateInfo(createdAt, "WEBDAV_CREATED");
        if (modifiedAt > 0L) return new DateInfo(0L, "WEBDAV_MODIFIED");
        return null;
    }

    static DateInfo fromVideoMetadata(String value) {
        long time = parseFlexible(value);
        return time > 0L ? new DateInfo(time, "VIDEO_METADATA") : null;
    }

    /**
     * Reads Apple's QuickTime metadata creation date (com.apple.quicktime.creationdate).
     * iPhone videos commonly store the capture date here rather than in the generic
     * date field returned by MediaMetadataRetriever.
     */
    static DateInfo fromQuickTimeMetadata(byte[] bytes) {
        if (bytes == null || bytes.length == 0) return null;
        DateInfo info = readQuickTimeCreationDate(bytes);
        if (info != null) return info;

        byte[] movieAtom = extractQuickTimeMovieAtom(bytes);
        return movieAtom == null ? null : readQuickTimeCreationDate(movieAtom);
    }

    static DateInfo fromQuickTimeCreationDate(String value) {
        long time = parseFlexible(value);
        return time > 0L ? new DateInfo(time, "QUICKTIME_CREATION_DATE") : null;
    }

    private static DateInfo readQuickTimeCreationDate(byte[] bytes) {
        try {
            Metadata metadata = QuickTimeMetadataReader.readMetadata(
                    new ByteArrayInputStream(bytes));
            for (QuickTimeMetadataDirectory directory
                    : metadata.getDirectoriesOfType(QuickTimeMetadataDirectory.class)) {
                DateInfo info = fromQuickTimeCreationDate(
                        directory.getString(QuickTimeMetadataDirectory.TAG_CREATION_DATE));
                if (info != null) return info;
            }
        } catch (Exception ignored) {
            // A prefix may end before the movie atom; the caller can try a suffix range.
        }
        return null;
    }

    /**
     * Extracts a complete top-level moov atom from a bounded prefix/suffix window.
     * QuickTime files often place moov at the end, so parsing a raw tail would start
     * in the middle of another atom and must not be passed directly to the reader.
     */
    private static byte[] extractQuickTimeMovieAtom(byte[] bytes) {
        if (bytes == null || bytes.length < 8) return null;
        for (int typeOffset = 4; typeOffset <= bytes.length - 4; typeOffset++) {
            if (bytes[typeOffset] != 'm' || bytes[typeOffset + 1] != 'o'
                    || bytes[typeOffset + 2] != 'o' || bytes[typeOffset + 3] != 'v') {
                continue;
            }

            int atomStart = typeOffset - 4;
            long atomSize = readUnsignedInt32(bytes, atomStart);
            int headerSize = 8;
            if (atomSize == 1L) {
                if (typeOffset + 12 > bytes.length) continue;
                atomSize = readUnsignedInt64(bytes, typeOffset + 4);
                headerSize = 16;
            } else if (atomSize == 0L) {
                atomSize = bytes.length - atomStart;
            }

            long available = bytes.length - (long) atomStart;
            if (atomSize < headerSize || atomSize > available
                    || atomSize > Integer.MAX_VALUE) {
                continue;
            }
            return Arrays.copyOfRange(bytes, atomStart, atomStart + (int) atomSize);
        }
        return null;
    }

    private static long readUnsignedInt32(byte[] bytes, int offset) {
        return ((bytes[offset] & 0xFFL) << 24)
                | ((bytes[offset + 1] & 0xFFL) << 16)
                | ((bytes[offset + 2] & 0xFFL) << 8)
                | (bytes[offset + 3] & 0xFFL);
    }

    private static long readUnsignedInt64(byte[] bytes, int offset) {
        long value = 0L;
        for (int i = 0; i < 8; i++) {
            value = (value << 8) | (bytes[offset + i] & 0xFFL);
        }
        return value;
    }

    static DateInfo fromFilename(String filename) {
        if (filename == null || filename.trim().isEmpty()) return null;
        String name = filename.trim();
        Matcher m = PIXEL.matcher(name);
        if (m.find()) {
            DateInfo d = groups(m, true, "FILENAME_PIXEL_UTC");
            if (d != null) return d;
        }
        m = CAMERA_COMPACT.matcher(name);
        if (m.find()) {
            DateInfo d = groups(m, false, "FILENAME_COMPACT_TIMESTAMP");
            if (d != null) return d;
        }
        m = CAMERA.matcher(name);
        if (m.find()) {
            DateInfo d = groups(m, false, "FILENAME_TIMESTAMP");
            if (d != null) return d;
        }
        // Some Android/iOS video exports use "yyyy-MM-dd HH.mm.ss.MOV".
        // This is an actual capture timestamp, not the server's modification time.
        m = VIDEO_DOTTED_DATE.matcher(name);
        if (m.find()) {
            DateInfo d = groups(m, false, "FILENAME_VIDEO_TIMESTAMP");
            if (d != null) return d;
        }
        m = SCREENSHOT.matcher(name);
        if (m.find()) {
            DateInfo d = groups(m, false, "FILENAME_TIMESTAMP");
            if (d != null) return d;
        }
        m = SCREENSHOT_COMPACT.matcher(name);
        if (m.find()) {
            DateInfo d = groups(m, false, "FILENAME_TIMESTAMP");
            if (d != null) return d;
        }
        m = GENERIC.matcher(name);
        if (m.find()) {
            DateInfo d = groups(m, false, "FILENAME_TIMESTAMP");
            if (d != null) return d;
        }
        m = WHATSAPP_LONG.matcher(name);
        if (m.find()) {
            try {
                int y = num(m, 1), mo = num(m, 2), d = num(m, 3);
                if (m.group(4) == null) return dateOnly(y, mo, d, "FILENAME_DATE");
                int h = num(m, 4), min = num(m, 5), sec = num(m, 6);
                String ap = m.group(7);
                if (ap != null) {
                    if (h < 1 || h > 12) return null;
                    h = "AM".equalsIgnoreCase(ap) ? (h == 12 ? 0 : h)
                            : (h == 12 ? 12 : h + 12);
                }
                return local(y, mo, d, h, min, sec, 0, "FILENAME_TIMESTAMP");
            } catch (Exception ignored) { }
        }
        m = WHATSAPP.matcher(name);
        if (m.find()) return dateOnly(num(m, 1), num(m, 2), num(m, 3), "FILENAME_DATE");

        m = EPOCH.matcher(name);
        if (m.find()) {
            try {
                String digits = m.group(1);
                long time = Long.parseLong(digits);
                if (digits.length() == 10) time *= 1000L;
                if (valid(time)) return new DateInfo(time, "FILENAME_EPOCH");
            } catch (NumberFormatException ignored) { }
        }
        return null;
    }

    private static DateInfo fromXmp(byte[] bytes) {
        if (bytes == null || bytes.length == 0) return null;
        String xml = new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
        Matcher m = XMP_ATTRIBUTE.matcher(xml);
        if (m.find()) {
            long time = parseFlexible(m.group(1));
            if (time > 0L) return new DateInfo(time, "XMP_CREATE_DATE");
        }
        m = XMP_ELEMENT.matcher(xml);
        if (m.find()) {
            long time = parseFlexible(m.group(1));
            if (time > 0L) return new DateInfo(time, "XMP_CREATE_DATE");
        }
        return null;
    }

    private static DateInfo fromIptc(byte[] bytes) {
        try {
            Metadata metadata = ImageMetadataReader.readMetadata(new ByteArrayInputStream(bytes));
            String date = null, time = null;
            for (Directory directory : metadata.getDirectories()) {
                String name = directory.getName() == null ? ""
                        : directory.getName().toLowerCase(Locale.US);
                if (!name.contains("iptc")) continue;
                for (Tag tag : directory.getTags()) {
                    String tagName = tag.getTagName() == null ? ""
                            : tag.getTagName().toLowerCase(Locale.US);
                    try {
                        String value = directory.getString(tag.getTagType());
                        if (value == null || value.trim().isEmpty()) {
                            value = directory.getDescription(tag.getTagType());
                        }
                        if (tagName.contains("date created")) date = value;
                        else if (tagName.contains("time created")) time = value;
                    } catch (Exception ignored) { }
                }
            }
            return parseIptc(date, time);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static DateInfo parseIptc(String date, String time) {
        if (date == null || date.trim().isEmpty()) return null;
        String digits = date.replaceAll("[^0-9]", "");
        if (digits.length() < 8) return null;
        try {
            int y = Integer.parseInt(digits.substring(0, 4));
            int mo = Integer.parseInt(digits.substring(4, 6));
            int d = Integer.parseInt(digits.substring(6, 8));
            if (time == null || time.trim().isEmpty()) {
                return dateOnly(y, mo, d, "IPTC_DATE");
            }
            Matcher m = Pattern.compile("^(\\d{2}):?(\\d{2}):?(\\d{2})(?:\\.(\\d+))?([+-]\\d{2}:?\\d{2})?$")
                    .matcher(time.trim());
            if (!m.matches()) return dateOnly(y, mo, d, "IPTC_DATE");
            int h = Integer.parseInt(m.group(1));
            int min = Integer.parseInt(m.group(2));
            int sec = Integer.parseInt(m.group(3));
            String zone = m.group(5);
            if (zone != null) {
                if (zone.matches("[+-]\\d{4}")) zone = zone.substring(0, 3) + ":" + zone.substring(3);
                LocalDateTime dt = LocalDateTime.of(y, mo, d, h, min, sec);
                long timestamp = dt.toInstant(ZoneOffset.of(zone)).toEpochMilli();
                return valid(timestamp) ? new DateInfo(timestamp, "IPTC_DATE_TIME") : null;
            }
            return local(y, mo, d, h, min, sec, 0, "IPTC_DATE_TIME");
        } catch (Exception ignored) {
            return null;
        }
    }

    private static DateInfo groups(Matcher m, boolean utc, String source) {
        try {
            int y = num(m, 1), mo = num(m, 2), d = num(m, 3);
            int h = num(m, 4), min = num(m, 5), sec = num(m, 6);
            String sub = m.groupCount() >= 7 ? m.group(7) : null;
            int millis = sub == null || sub.isEmpty() ? 0
                    : Integer.parseInt((sub + "00").substring(0, 3));
            return local(y, mo, d, h, min, sec, millis, utc, source);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static int num(Matcher m, int group) {
        return Integer.parseInt(m.group(group));
    }

    private static DateInfo dateOnly(int y, int mo, int d, String source) {
        // Noon is used only when a source supplies a date but no time.
        return local(y, mo, d, 12, 0, 0, 0, source);
    }

    private static DateInfo local(int y, int mo, int d, int h, int min,
                                  int sec, int millis, String source) {
        return local(y, mo, d, h, min, sec, millis, false, source);
    }

    private static DateInfo local(int y, int mo, int d, int h, int min,
                                  int sec, int millis, boolean utc, String source) {
        try {
            LocalDateTime date = LocalDateTime.of(y, mo, d, h, min, sec, millis * 1000000);
            long timestamp = utc ? date.toInstant(ZoneOffset.UTC).toEpochMilli()
                    : date.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
            return valid(timestamp) ? new DateInfo(timestamp, source) : null;
        } catch (Exception ignored) {
            return null;
        }
    }

    private static long parseExif(String value, String offset) {
        if (value == null || value.trim().isEmpty()) return 0L;
        String date = value.trim();
        if (offset != null && !offset.trim().isEmpty()) {
            String iso = date.replaceFirst("^(\\d{4}):(\\d{2}):(\\d{2}) ",
                    "$1-$2-$3T");
            String zone = offset.trim();
            if (zone.matches("[+-]\\d{4}")) zone = zone.substring(0, 3) + ":" + zone.substring(3);
            long time = parseFlexible(iso + zone);
            if (time > 0L) return time;
        }
        return parseFlexible(date);
    }

    private static long parseFlexible(String value) {
        if (value == null || value.trim().isEmpty()) return 0L;
        String text = value.trim();
        try {
            long t = OffsetDateTime.parse(text, DateTimeFormatter.ISO_DATE_TIME)
                    .toInstant().toEpochMilli();
            if (valid(t)) return t;
        } catch (Exception ignored) { }
        try {
            long t = Instant.parse(text).toEpochMilli();
            if (valid(t)) return t;
        } catch (Exception ignored) { }
        try {
            long t = LocalDateTime.parse(text, DateTimeFormatter.ISO_LOCAL_DATE_TIME)
                    .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
            if (valid(t)) return t;
        } catch (Exception ignored) { }

        String[] patterns = {
                "yyyy:MM:dd HH:mm:ssXXX", "yyyy-MM-dd HH:mm:ssXXX",
                "yyyy:MM:dd HH:mm:ss", "yyyy-MM-dd HH:mm:ss",
                "yyyyMMdd'T'HHmmss.SSSX", "yyyyMMdd'T'HHmmssX",
                "yyyyMMdd HHmmss", "yyyyMMddHHmmss"
        };
        for (String pattern : patterns) {
            try {
                SimpleDateFormat format = new SimpleDateFormat(pattern, Locale.US);
                format.setLenient(false);
                if (pattern.endsWith("X")) format.setTimeZone(TimeZone.getTimeZone("UTC"));
                Date parsed = format.parse(text);
                if (parsed != null && valid(parsed.getTime())) return parsed.getTime();
            } catch (ParseException ignored) { }
        }
        String dateOnly = text.length() > 10 ? text.substring(0, 10) : text;
        try {
            LocalDate date = LocalDate.parse(dateOnly, DateTimeFormatter.ISO_LOCAL_DATE);
            long t = date.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
            if (valid(t)) return t;
        } catch (Exception ignored) { }
        try {
            LocalDate date = LocalDate.parse(dateOnly, DateTimeFormatter.ofPattern("yyyy:MM:dd"));
            long t = date.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
            if (valid(t)) return t;
        } catch (Exception ignored) { }
        return 0L;
    }

    private static boolean valid(long timestamp) {
        return timestamp >= EARLIEST && timestamp <= LATEST;
    }
}
