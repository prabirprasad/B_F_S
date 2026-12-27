package com.blinkut.aiops.logs;
import com.blinkut.aiops.config.AiOpsProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

@Component
public class LogStore {
    private static final int MAX_RESULTS = 10_000;
    private static final Pattern STATUS = Pattern.compile("(?:^|\\s)status=(\\d{3})(?:\\s|$)");
    private static final Pattern PATH = Pattern.compile("(?:^|\\s)path=([^\\s]+)");
    private final AiOpsProperties properties;
    private final ObjectMapper mapper;
    public LogStore(AiOpsProperties properties, ObjectMapper mapper) {
        this.properties = properties; this.mapper = mapper;
    }
    public List<LogEvent> query(Instant from, Instant to, String service, String contains, String correlationId, Integer minStatus) {
        Path root = Path.of(properties.logDir() == null || properties.logDir().isBlank() ? "logs" : properties.logDir());
        if (!Files.isDirectory(root)) return List.of();
        try (Stream<Path> files = Files.walk(root)) {
            return files.filter(Files::isRegularFile)
                .filter(p -> { String n=p.getFileName().toString().toLowerCase(Locale.ROOT); return n.endsWith(".log")||n.endsWith(".json")||n.endsWith(".jsonl"); })
                .flatMap(this::readLines)
                .filter(e -> matches(e,from,to,service,contains,correlationId,minStatus))
                .sorted(Comparator.comparing(LogEvent::timestamp,Comparator.nullsLast(Comparator.reverseOrder())))
                .limit(MAX_RESULTS).toList();
        } catch(IOException ex) { return List.of(); }
    }
    private Stream<LogEvent> readLines(Path p) {
        try { return Files.lines(p).map(this::parse).filter(e -> e != null); }
        catch(IOException ex) { return Stream.empty(); }
    }
    private LogEvent parse(String line) {
        try {
            JsonNode n=mapper.readTree(line); if(n==null||!n.isObject()) return null;
            String msg=value(first(n,"message","msg"));
            Integer status=integer(first(n,"status","statusCode","httpStatus","http_status"));
            String path=value(first(n,"path","request_uri","uri","http.path"));
            if(msg!=null) {
                if(status==null) { Matcher m=STATUS.matcher(msg); if(m.find()) status=Integer.valueOf(m.group(1)); }
                if(path==null) { Matcher m=PATH.matcher(msg); if(m.find()) path=m.group(1); }
            }
            return new LogEvent(instant(first(n,"@timestamp","timestamp","time")),
                value(first(n,"service","application","app")), value(first(n,"level","severity")),
                msg,status,path,value(first(n,"correlationId","correlation_id","traceId","trace_id")));
        } catch(Exception ignored) { return null; }
    }
    private boolean matches(LogEvent e,Instant from,Instant to,String service,String contains,String correlationId,Integer minStatus) {
        if(from!=null&&(e.timestamp()==null||e.timestamp().isBefore(from))) return false;
        if(to!=null&&(e.timestamp()==null||e.timestamp().isAfter(to))) return false;
        if(service!=null&&!service.isBlank()&&!has(e.service(),service)) return false;
        if(contains!=null&&!contains.isBlank()&&!has(e.message(),contains)&&!has(e.path(),contains)) return false;
        if(correlationId!=null&&!correlationId.isBlank()&&!correlationId.equals(e.correlationId())) return false;
        return minStatus==null||(e.status()!=null&&e.status()>=minStatus);
    }
    private static JsonNode first(JsonNode n,String... keys) { for(String k:keys){JsonNode v=n.get(k);if(v!=null&&!v.isNull())return v;}return null; }
    private static String value(JsonNode n) { return n==null||n.isNull()?null:n.asText(); }
    private static Integer integer(JsonNode n) { if(n==null||n.isNull())return null;try{return n.isNumber()?n.asInt():Integer.valueOf(n.asText());}catch(NumberFormatException e){return null;} }
    private static Instant instant(JsonNode n) { String s=value(n);if(s==null||s.isBlank())return null;try{return Instant.parse(s);}catch(DateTimeParseException e){return null;} }
    private static boolean has(String value,String q) { return value!=null&&value.toLowerCase(Locale.ROOT).contains(q.toLowerCase(Locale.ROOT)); }
}