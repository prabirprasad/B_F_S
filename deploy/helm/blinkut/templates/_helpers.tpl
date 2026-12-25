{{- define "blinkut.name" -}}
blinkut
{{- end -}}

{{- define "blinkut.labels" -}}
app.kubernetes.io/name: {{ include "blinkut.name" . }}
app.kubernetes.io/instance: {{ .Release.Name }}
{{- end -}}
