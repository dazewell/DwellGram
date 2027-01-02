// Sanity-checks the Extera and Gboard theme assets before a PR. Not a build gate, and it needs no build
// step or dependencies. A mistyped or unknown value is invisible on a themed screen: it resolves to 0
// (transparent), or the key is dropped and its default shows.
//
// The Extera assets are exteraGram's monet_light/monet_dark, copied as they are. The Gboard ones are the same
// files with the keyboard's tones in the composer, and white pages in the light one. It checks that:
//
//   1. the first line is the right monetScheme, which is what makes Theme read the file with ExteraMonet;
//   2. ThemeColors knows every key;
//   3. ExteraMonet can resolve every value, and every @reference ends at a real key without a cycle;
//   4. all four files carry the same keys;
//   5. the last line ends in a newline, without which Theme drops it.
//
// Run from the repo root and paste the output in the PR body. To see how an Extera asset differs from a newer
// exteraGram, diff it against that source.
//
//     java Tools/scripts/VerifyExteraThemes.java

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class VerifyExteraThemes {
    private static final Path ASSETS = Path.of("TMessagesProj/src/main/assets");
    private static final Path JAVA = Path.of("TMessagesProj/src/main/java");
    private static final Pattern MODIFIERS = Pattern.compile("^(.+?)\\(([aslt]=\\d{1,3}(?:,[aslt]=\\d{1,3})*)\\)$");

    public static void main(String[] args) throws IOException {
        Set<String> keys = find(JAVA.resolve("org/telegram/ui/ActionBar/ThemeColors.java"), "colorKeysMap\\.put\\(\\w+,\\s*\"([^\"]+)\"\\)");
        Set<String> names = find(JAVA.resolve("com/dazewell/gram/exteratheme/ExteraMonet.java"), "(?:role|PALETTE\\.put|FIXED\\.put)\\(\"(\\w+)\"");
        names.addAll(find(JAVA.resolve("tw/nekomimi/nekogram/helpers/MonetHelper.java"), "put\\(\"(monetGboard\\w+)\""));
        System.out.println(keys.size() + " theme keys, " + names.size() + " color names");

        boolean ok = true;
        Set<String> first = null;
        for (String asset : List.of("monet_extera_light", "monet_extera_dark", "monet_gboard_light", "monet_gboard_dark")) {
            String text = Files.readString(ASSETS.resolve(asset + ".attheme"));
            List<String> problems = new ArrayList<>();
            Map<String, String> values = new LinkedHashMap<>();
            for (String line : text.split("\n")) {
                int eq = line.indexOf('=');
                if (eq > 0 && values.put(line.substring(0, eq), line.substring(eq + 1)) != null) {
                    problems.add("duplicate " + line);
                }
            }
            String scheme = "monetScheme=" + (asset.endsWith("dark") ? "dark" : "light");
            if (!text.startsWith(scheme + "\n")) {
                problems.add("first line is not " + scheme);
            }
            if (!text.endsWith("\n")) {
                problems.add("no newline at the end");
            }
            values.remove("monetScheme");
            // ExteraMonet.mutedCounterTextKey() relies on this pair
            if (!"secondaryContainer".equals(values.get("chats_unreadCounterMuted")) || !"onSecondaryContainer".equals(values.get("sharedMedia_linkPlaceholderText"))) {
                problems.add("sharedMedia_linkPlaceholderText is not the text colour of chats_unreadCounterMuted");
            }
            values.forEach((key, value) -> {
                if (!keys.contains(key)) {
                    problems.add("unknown key " + key);
                }
                if (!resolves(key, values, names, keys, new HashSet<>())) {
                    problems.add("unreadable " + key + "=" + value);
                }
            });
            if (first == null) {
                first = values.keySet();
            } else if (!first.equals(values.keySet())) {
                Set<String> odd = new TreeSet<>(first);
                odd.removeAll(values.keySet());
                Set<String> extra = new TreeSet<>(values.keySet());
                extra.removeAll(first);
                problems.add("keys differ from monet_extera_light: missing " + odd + ", extra " + extra);
            }
            System.out.println(asset + ": " + values.size() + " keys, " + (problems.isEmpty() ? "ok" : problems));
            ok &= problems.isEmpty();
        }
        System.out.println(ok ? "OK" : "FAILED");
        if (!ok) {
            System.exit(1);
        }
    }

    private static Set<String> find(Path source, String regex) throws IOException {
        Set<String> found = new TreeSet<>();
        Matcher m = Pattern.compile(regex).matcher(Files.readString(source));
        while (m.find()) {
            found.add(m.group(1));
        }
        if (found.isEmpty()) {
            throw new IllegalStateException("nothing matched in " + source);
        }
        return found;
    }

    // ExteraMonet.read() and ExteraToken.parse(), as a yes or no.
    private static boolean resolves(String key, Map<String, String> values, Set<String> names, Set<String> keys, Set<String> visiting) {
        String value = values.get(key);
        if (value == null) {
            return keys.contains(key); // falls back to the key's default
        }
        if (!visiting.add(key)) {
            return false;
        }
        boolean reference = value.startsWith("@");
        if (!reference && value.endsWith("h") && value.chars().anyMatch(Character::isDigit)) {
            value = value.substring(0, value.length() - 1);
        }
        Matcher m = MODIFIERS.matcher(value);
        if (m.matches()) {
            value = m.group(1);
        }
        if (reference) {
            return resolves(value.substring(1), values, names, keys, visiting);
        }
        if (value.matches("-?\\d+")) {
            long number = Long.parseLong(value);
            return number == (int) number;
        }
        return value.matches("#([0-9A-Fa-f]{6}|[0-9A-Fa-f]{8})") || names.contains(value);
    }
}
