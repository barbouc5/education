#!/bin/sh
set -eu

mkdir -p /robot/e2e/tests /robot/e2e/resources /robot/results

copy_missing() {
  source_directory="$1"
  target_directory="$2"
  if [ -d "$source_directory" ]; then
    for source_file in "$source_directory"/*; do
      [ -e "$source_file" ] || continue
      target_file="$target_directory/$(basename "$source_file")"
      if [ ! -e "$target_file" ]; then
        cp -R "$source_file" "$target_file"
      fi
    done
  fi
}

copy_missing /seed/tests /robot/e2e/tests
copy_missing /seed/resources /robot/e2e/resources

exec java -jar /app/app.jar
