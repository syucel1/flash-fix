#!/bin/sh
# Loads the TuringFix index template, ILM policy and ingest pipeline into Elasticsearch, then the
# data view, saved searches and dashboard into Kibana. Safe to run again: everything is a PUT or
# an overwrite.
set -eu

ES=${ES:-http://elasticsearch:9200}
KIBANA=${KIBANA:-http://kibana:5601}
CFG=${CFG:-/config}

put() {
  echo "PUT $1"
  curl -fsS -X PUT "$ES/$1" -H 'Content-Type: application/json' --data-binary "@$2"
  echo
}

put _ilm/policy/turingfix "$CFG/elasticsearch/ilm-policy.json"
put _ingest/pipeline/turingfix "$CFG/elasticsearch/ingest-pipeline.json"
put _index_template/turingfix "$CFG/elasticsearch/index-template.json"

echo "importing Kibana saved objects"
curl -fsS -X POST "$KIBANA/api/saved_objects/_import?overwrite=true" \
  -H 'kbn-xsrf: true' \
  --form file=@"$CFG/kibana/turingfix-saved-objects.ndjson"
echo
echo "setup done"
