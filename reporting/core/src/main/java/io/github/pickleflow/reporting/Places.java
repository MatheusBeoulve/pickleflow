package io.github.pickleflow.reporting;

import org.jspecify.annotations.Nullable;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Arrays;
import java.util.List;

/** Where a report in a file writes a place the run gives: relative to the file, as every place in a file is. */
final class Places {

    private Places() {
    }

    /**
     * @param file the report's file, or {@code null} when it is not written to one
     * @param uri  a place, as the run gives it, or {@code null}
     * @return the place relative to the file when both are files on the same drive and host, else as given; empty for
     *         {@code null}
     */
    static String relative(@Nullable URI file, @Nullable String uri) {
        if (uri == null) {
            return "";
        }
        if (file == null || !"file".equals(file.getScheme())) {
            return uri;
        }
        URI place;
        try {
            place = new URI(uri);
        } catch (URISyntaxException e) {
            return uri;
        }
        if (!"file".equals(place.getScheme()) || place.getPath() == null || file.getPath() == null
                || !sameHost(place.getAuthority(), file.getAuthority())) {
            return uri;
        }
        List<String> from = segments(file.normalize().getPath());
        from = from.subList(0, Math.max(0, from.size() - 1));
        List<String> to = segments(place.normalize().getPath());
        if (!from.isEmpty() && !to.isEmpty() && (drive(from.get(0)) || drive(to.get(0)))
                && !from.get(0).equalsIgnoreCase(to.get(0))) {
            return uri;
        }
        int common = 0;
        while (common < from.size() && common < to.size() - 1 && same(from.get(common), to.get(common))) {
            common++;
        }
        StringBuilder relative = new StringBuilder();
        for (int i = common; i < from.size(); i++) {
            relative.append("../");
        }
        relative.append(String.join("/", to.subList(common, to.size())));
        try {
            return new URI(null, null, relative.toString(), null).toASCIIString();
        } catch (URISyntaxException e) {
            return uri;
        }
    }

    private static List<String> segments(String path) {
        return Arrays.stream(path.split("/")).filter(segment -> !segment.isEmpty()).toList();
    }

    /** Whether two folders are one: a drive however written. */
    private static boolean same(String one, String other) {
        return one.equals(other) || (drive(one) && one.equalsIgnoreCase(other));
    }

    private static boolean drive(String segment) {
        return segment.length() == 2 && segment.charAt(1) == ':' && Character.isLetter(segment.charAt(0));
    }

    private static boolean sameHost(@Nullable String one, @Nullable String other) {
        if (one == null || one.isEmpty()) {
            return other == null || other.isEmpty();
        }
        return one.equalsIgnoreCase(other);
    }
}
