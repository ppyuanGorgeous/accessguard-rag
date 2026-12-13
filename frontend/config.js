// Base URLs for the local docker-compose stack. Edit these if you're running
// against different ports/hosts (e.g. a remote deployment) - nothing else in
// this frontend needs to change.
const CONFIG = {
  identityBaseUrl: "http://localhost:8081",
  ingestionBaseUrl: "http://localhost:8082",
  retrievalBaseUrl: "http://localhost:8085",
  auditBaseUrl: "http://localhost:8086",
};
