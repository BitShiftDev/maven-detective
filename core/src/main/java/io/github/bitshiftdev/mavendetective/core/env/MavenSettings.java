package io.github.bitshiftdev.mavendetective.core.env;

import io.github.bitshiftdev.mavendetective.core.Texts;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Die Teile einer {@code settings.xml}, die Build Doctor prüft. */
public final class MavenSettings {

    private static final Pattern PLACEHOLDER = Pattern.compile("\\$\\{([^}$]+)}");
    /** {@code RemoteRepository.URL_PATTERN} aus Maven Resolver: Protokoll (auch {@code dav:http}) und Host. */
    private static final Pattern REPOSITORY_URL =
            Pattern.compile("([^:/]+(:[^:/]{2,}+(?=://))?):(//([^@/]*@)?([^/:]+))?.*");

    public static final class Mirror {
        public final String id;
        public final String url;
        public final String mirrorOf;

        Mirror(String id, String url, String mirrorOf) {
            this.id = id;
            this.url = url;
            this.mirrorOf = mirrorOf;
        }

        /** Mirror, der nicht aus einer settings.xml stammt (z. B. der eigene Nexus des Preflights). */
        public static Mirror of(String id, String url, String mirrorOf) {
            return new Mirror(id, url, mirrorOf);
        }

        /**
         * Mavens mirrorOf-Logik ({@code DefaultMirrorSelector.matchPattern}): {@code *}, {@code external:*},
         * {@code external:http:*}, Listen, {@code !id}. Wie Maven ohne {@code trim} je Listeneintrag – bei
         * {@code "a, b"} greift der Mirror für {@code b} nicht – und ein exakter Treffer beendet die Liste.
         */
        public boolean matches(String repositoryId, String repositoryUrl) {
            if (mirrorOf == null || repositoryId == null) {
                return false;
            }
            if ("*".equals(mirrorOf) || mirrorOf.equals(repositoryId)) {
                return true;
            }
            boolean matched = false;
            for (String p : mirrorOf.split(",")) {
                if (p.length() > 1 && p.startsWith("!")) {
                    if (p.substring(1).equals(repositoryId)) {
                        return false;
                    }
                } else if (p.equals(repositoryId)) {
                    return true;
                } else if (p.equals("external:*")) {
                    matched |= isExternal(repositoryUrl);
                } else if (p.equals("external:http:*")) {
                    matched |= isExternalHttp(repositoryUrl);
                } else if (p.equals("*")) {
                    matched = true;
                }
            }
            return matched;
        }

        private static boolean isExternal(String url) {
            return !isLocalHost(repositoryHost(url)) && !"file".equalsIgnoreCase(repositoryProtocol(url));
        }
    }

    /**
     * Repository, das Maven mit {@code external:http:*} trifft – so sperrt der {@code maven-default-http-blocker}
     * seit 3.8.1: http (auch {@code dav:http}), Host weder {@code localhost} noch {@code 127.0.0.1}.
     */
    public static boolean isExternalHttp(String url) {
        String protocol = repositoryProtocol(url);
        return ("http".equalsIgnoreCase(protocol) || "dav".equalsIgnoreCase(protocol)
                || "dav:http".equalsIgnoreCase(protocol) || "dav+http".equalsIgnoreCase(protocol))
                && !isLocalHost(repositoryHost(url));
    }

    private static boolean isLocalHost(String host) {
        return "localhost".equals(host) || "127.0.0.1".equals(host);
    }

    /** Ein {@code <proxy>}-Eintrag; Zugangsdaten werden nicht gelesen. */
    public static final class Proxy {
        public final String id;
        public final boolean active;
        public final String protocol;
        public final String host;
        public final int port;
        public final String nonProxyHosts;

        Proxy(String id, boolean active, String protocol, String host, int port, String nonProxyHosts) {
            this.id = id;
            this.active = active;
            this.protocol = protocol;
            this.host = host;
            this.port = port;
            this.nonProxyHosts = nonProxyHosts;
        }

        /**
         * Mavens {@code nonProxyHosts} ({@code DefaultProxySelector}): nur mit {@code |} getrennt, ohne {@code trim}
         * je Eintrag, {@code *} als Platzhalter, Groß/Klein egal. Ein Komma trennt bei Maven nichts.
         */
        public boolean bypasses(String targetHost) {
            if (nonProxyHosts == null || targetHost == null) {
                return false;
            }
            for (String p : nonProxyHosts.split("\\|")) {
                if (p.isEmpty()) {
                    continue;
                }
                String regex = Pattern.quote(p).replace("*", "\\E.*\\Q");
                if (Pattern.compile(regex, Pattern.CASE_INSENSITIVE).matcher(targetHost).matches()) {
                    return true;
                }
            }
            return false;
        }
    }

    private final Path file;
    private final List<String> lines;
    private final List<String> serverIds;
    private final List<Mirror> mirrors;
    private final List<String> pluginGroups;
    private final List<Proxy> proxies;
    private final List<String> activeProfiles;
    private final Boolean offline;
    private final String localRepository;

    private MavenSettings(Path file, List<String> lines, List<String> serverIds, List<Mirror> mirrors,
                          List<String> pluginGroups, List<Proxy> proxies, List<String> activeProfiles, Boolean offline,
                          String localRepository) {
        this.file = file;
        this.lines = lines;
        this.serverIds = serverIds;
        this.mirrors = mirrors;
        this.pluginGroups = pluginGroups;
        this.proxies = proxies;
        this.activeProfiles = activeProfiles;
        this.offline = offline;
        this.localRepository = localRepository;
    }

    /** Liest die Datei mit Umgebung und System-Properties dieser JVM (siehe {@link #read(Path, Map, Path)}). */
    public static MavenSettings read(Path file) throws IOException {
        return read(file, System.getenv(), null);
    }

    /**
     * Liest die Datei; liefert {@code null}, wenn sie fehlt. Wirft bei ungültigem XML. Platzhalter in den Werten werden
     * wie in Maven ersetzt: {@code ${env.X}} aus {@code env}, {@code ${user.home}} aus {@code userHome} (sonst
     * System-Property), andere aus den System-Properties. Was sich nicht auflösen lässt, bleibt stehen (wie in Maven);
     * Aufrufer behandeln Werte mit {@code ${} als unbekannt.
     */
    public static MavenSettings read(Path file, Map<String, String> env, Path userHome) throws IOException {
        if (file == null || !Files.isRegularFile(file)) {
            return null;
        }
        Interpolator in = new Interpolator(env, userHome);
        byte[] bytes = Files.readAllBytes(file);
        List<String> lines = new ArrayList<String>();
        Collections.addAll(lines, new String(bytes, StandardCharsets.UTF_8).split("\\r?\\n", -1));
        Document doc;
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            f.setNamespaceAware(false);
            f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            DocumentBuilder b = f.newDocumentBuilder();
            b.setErrorHandler(null);
            doc = b.parse(file.toFile());
        } catch (Exception e) {
            throw new IOException(Texts.t("settings.invalid", file, e.getMessage()), e);
        }
        Element root = doc.getDocumentElement();
        List<String> servers = new ArrayList<String>();
        for (Element server : children(child(root, "servers"), "server")) {
            servers.add(in.text(child(server, "id")));
        }
        List<Mirror> mirrors = new ArrayList<Mirror>();
        for (Element m : children(child(root, "mirrors"), "mirror")) {
            mirrors.add(new Mirror(in.text(child(m, "id")), in.text(child(m, "url")), in.text(child(m, "mirrorOf"))));
        }
        List<String> groups = new ArrayList<String>();
        for (Element g : children(child(root, "pluginGroups"), "pluginGroup")) {
            groups.add(in.text(g));
        }
        List<Proxy> proxies = new ArrayList<Proxy>();
        for (Element p : children(child(root, "proxies"), "proxy")) {
            String active = in.text(child(p, "active"));
            String protocol = in.text(child(p, "protocol"));
            String port = in.text(child(p, "port"));
            int portNumber = 8080;
            try {
                portNumber = port == null ? 8080 : Integer.parseInt(port);
            } catch (NumberFormatException ignored) {
                // Mavens Standard
            }
            String host = in.text(child(p, "host"));
            proxies.add(new Proxy(in.text(child(p, "id")), active == null || Boolean.parseBoolean(active),
                    protocol == null ? "http" : protocol, unresolved(host) ? null : host, portNumber,
                    in.text(child(p, "nonProxyHosts"))));
        }
        List<String> activeProfiles = new ArrayList<String>();
        for (Element p : children(child(root, "activeProfiles"), "activeProfile")) {
            String id = in.text(p);
            if (id != null && !id.trim().isEmpty()) {
                activeProfiles.add(id.trim());
            }
        }
        String offlineText = in.text(child(root, "offline"));
        Boolean offline = offlineText == null || unresolved(offlineText) ? null : Boolean.valueOf(offlineText.trim());
        String localRepository = in.text(child(root, "localRepository"));
        return new MavenSettings(file, lines, servers, mirrors, groups, proxies, activeProfiles, offline,
                unresolved(localRepository) ? null : localRepository);
    }

    /** Wert mit Platzhalter, den weder Umgebung noch System-Properties auflösen: Maven sieht etwas anderes als wir. */
    public static boolean unresolved(String value) {
        return value != null && value.contains("${");
    }

    /** Ersetzt Platzhalter wie Mavens Settings-Interpolation (Umgebung, System-Properties). */
    private static final class Interpolator {
        private final Map<String, String> env;
        private final Path userHome;

        Interpolator(Map<String, String> env, Path userHome) {
            this.env = env;
            this.userHome = userHome;
        }

        String text(Element e) {
            return interpolate(MavenSettings.text(e));
        }

        String interpolate(String value) {
            if (value == null || !value.contains("${")) {
                return value;
            }
            Matcher m = PLACEHOLDER.matcher(value);
            StringBuffer out = new StringBuffer();
            while (m.find()) {
                String replacement = lookup(m.group(1).trim());
                m.appendReplacement(out, Matcher.quoteReplacement(replacement == null ? m.group() : replacement));
            }
            m.appendTail(out);
            return out.toString();
        }

        private String lookup(String name) {
            if (name.startsWith("env.")) {
                return env == null ? null : env.get(name.substring(4));
            }
            if ("user.home".equals(name) && userHome != null) {
                return userHome.toString();
            }
            String value;
            try {
                value = System.getProperty(name);
            } catch (SecurityException e) {
                value = null;
            }
            // Maven fragt zuletzt die Umgebung, auch ohne "env." davor (EnvarBasedValueSource)
            return value != null || env == null ? value : env.get(name);
        }
    }

    public Path getFile() { return file; }

    /** Zeilen der Datei (Zeile n = Index n - 1), für Suchen mit eigener Regex. */
    public List<String> getLines() { return Collections.unmodifiableList(lines); }

    public List<String> getServerIds() { return serverIds; }

    public List<Mirror> getMirrors() { return mirrors; }

    public List<String> getPluginGroups() { return pluginGroups; }

    public List<Proxy> getProxies() { return proxies; }

    /** Erster aktiver Proxy für das Protokoll (wie Maven), oder {@code null}. */
    public Proxy activeProxy(String protocol) {
        for (Proxy p : proxies) {
            if (p.active && p.host != null && protocol.equalsIgnoreCase(p.protocol)) {
                return p;
            }
        }
        return null;
    }

    /** {@code <activeProfiles>}: wirken wie {@code -P} auch auf Profile der POMs. */
    public List<String> getActiveProfiles() { return Collections.unmodifiableList(activeProfiles); }

    public Boolean getOffline() { return offline; }

    public String getLocalRepository() { return localRepository; }

    /** Ein Eintrag samt der settings.xml, aus der er stammt. */
    public static final class Chosen<T> {
        public final T value;
        public final MavenSettings from;

        Chosen(T value, MavenSettings from) {
            this.value = value;
            this.from = from;
        }
    }

    /**
     * Mirror wie Maven über mehrere Dateien: Nutzer- und globale settings.xml werden zusammengeführt (Nutzer zuerst,
     * ein globaler Eintrag mit derselben ID fällt weg), dann gewinnt eine exakte ID über alle Dateien vor jedem
     * Muster ({@code DefaultMirrorSelector}). {@code null}, wenn keiner greift.
     */
    public static Chosen<Mirror> mirrorFor(List<MavenSettings> files, String repositoryId, String repositoryUrl) {
        for (int pass = 0; pass < 2; pass++) {
            Set<String> ids = new HashSet<String>();
            for (MavenSettings s : files) {
                List<String> here = new ArrayList<String>();
                for (Mirror m : s.mirrors) {
                    String id = m.id == null ? "default" : m.id;   // Mavens Standard-ID
                    if (ids.contains(id)) {
                        continue;
                    }
                    here.add(id);
                    boolean hit = pass == 0 ? m.mirrorOf != null && m.mirrorOf.trim().equals(repositoryId)
                            : m.matches(repositoryId, repositoryUrl);
                    if (hit) {
                        return new Chosen<Mirror>(m, s);
                    }
                }
                ids.addAll(here);
            }
        }
        return null;
    }

    /**
     * Proxy wie Mavens {@code DefaultProxySelector} über mehrere Dateien: aktive Proxies, deren
     * {@code nonProxyHosts} den Host nicht ausnehmen, je Protokoll der erste; für https ersatzweise der für http.
     */
    public static Proxy proxyFor(List<MavenSettings> files, String url) {
        String protocol = proxyProtocol(repositoryProtocol(url));
        String host = repositoryHost(url);
        Map<String, Proxy> candidates = new HashMap<String, Proxy>();
        Set<String> ids = new HashSet<String>();
        for (MavenSettings s : files) {
            List<String> here = new ArrayList<String>();
            for (Proxy p : s.proxies) {
                String id = p.id == null ? "default" : p.id;
                if (ids.contains(id)) {
                    continue;
                }
                here.add(id);
                if (!p.active || p.host == null || p.bypasses(host)) {
                    continue;
                }
                String key = p.protocol == null ? "http" : p.protocol.toLowerCase(Locale.ROOT);
                if (!candidates.containsKey(key)) {
                    candidates.put(key, p);
                }
            }
            ids.addAll(here);
        }
        Proxy p = candidates.get(protocol);
        return p == null && "https".equals(protocol) ? candidates.get("http") : p;
    }

    /** Protokoll, unter dem Maven den Proxy sucht: {@code davs} → https, {@code dav}/{@code dav:x} → http/x. */
    private static String proxyProtocol(String protocol) {
        String p = protocol.toLowerCase(Locale.ROOT);
        if ("davs".equals(p)) {
            return "https";
        }
        if ("dav".equals(p)) {
            return "http";
        }
        return p.startsWith("dav:") ? p.substring("dav:".length()) : p;
    }

    /** Protokoll einer Repository-URL wie {@code RemoteRepository} von Maven Resolver ({@code ""}, wenn unlesbar). */
    static String repositoryProtocol(String url) {
        Matcher m = url == null ? null : REPOSITORY_URL.matcher(url);
        return m != null && m.matches() ? m.group(1) : "";
    }

    /** Host einer Repository-URL wie {@code RemoteRepository} (ohne Zugangsdaten und Port; {@code ""}, wenn keiner). */
    static String repositoryHost(String url) {
        Matcher m = url == null ? null : REPOSITORY_URL.matcher(url);
        return m != null && m.matches() && m.group(5) != null ? m.group(5) : "";
    }

    /** Erster Mirror, der für das Repository greift – so wählt ihn auch Maven. */
    public Mirror mirrorFor(String repositoryId, String repositoryUrl) {
        for (Mirror m : mirrors) {
            if (m.mirrorOf != null && m.mirrorOf.trim().equals(repositoryId)) {
                return m;
            }
        }
        for (Mirror m : mirrors) {
            if (m.matches(repositoryId, repositoryUrl)) {
                return m;
            }
        }
        return null;
    }

    /** Zeile (ab 1), in der der Text zuerst vorkommt, oder -1. */
    public int lineOf(String needle) {
        return lineOf(lines, needle);
    }

    public static int lineOf(List<String> lines, String needle) {
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).contains(needle)) {
                return i + 1;
            }
        }
        return -1;
    }

    private static Element child(Element parent, String name) {
        if (parent == null) {
            return null;
        }
        NodeList nl = parent.getChildNodes();
        for (int i = 0; i < nl.getLength(); i++) {
            Node n = nl.item(i);
            if (n instanceof Element && name.equals(((Element) n).getTagName())) {
                return (Element) n;
            }
        }
        return null;
    }

    private static List<Element> children(Element parent, String name) {
        List<Element> out = new ArrayList<Element>();
        if (parent == null) {
            return out;
        }
        NodeList nl = parent.getChildNodes();
        for (int i = 0; i < nl.getLength(); i++) {
            Node n = nl.item(i);
            if (n instanceof Element && name.equals(((Element) n).getTagName())) {
                out.add((Element) n);
            }
        }
        return out;
    }

    private static String text(Element e) {
        return e == null ? null : e.getTextContent().trim();
    }
}
