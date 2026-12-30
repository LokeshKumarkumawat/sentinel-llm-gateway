{{- /* The strict rules for every container in this chart. Kubernetes calls this level "restricted". */ -}}
{{- define "pod.security" -}}
enableServiceLinks: false        # or Kubernetes adds REDIS_PORT=tcp://... and KAFKA_PORT=..., and breaks our settings
automountServiceAccountToken: false
securityContext:
  runAsNonRoot: true
  runAsUser: {{ .user }}
  runAsGroup: {{ .group | default .user }}
  fsGroup: {{ .group | default .user }}
  seccompProfile: { type: RuntimeDefault }
{{- end -}}

{{- define "container.security" -}}
securityContext:
  allowPrivilegeEscalation: false
  readOnlyRootFilesystem: {{ if hasKey . "readOnly" }}{{ .readOnly }}{{ else }}true{{ end }}
  capabilities: { drop: [ALL] }
{{- end -}}

{{- /* One value from the secret. Every container gets only the secrets it needs. */ -}}
{{- define "secret.env" -}}
- name: {{ .key }}
  valueFrom: { secretKeyRef: { name: {{ .root.Values.secretName }}, key: {{ .key }}, optional: {{ .optional | default false }} } }
{{- end -}}
