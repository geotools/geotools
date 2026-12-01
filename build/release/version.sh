#!/bin/bash

# error out if any statements fail
set -e

function usage() {
  echo "$0 [info]"
  echo "$0 advance [<release>]"
  echo "$0 rename <release>"
  echo "$0 release <release> [<series>]"
  echo "$0 series <stable|maintenance|archive>"
  echo
  echo "Updates version references in the git checkout of the current directory,"
  echo "current version and series are read from pom.xml."
  echo
  echo " info    : Show current version and series (default)"
  echo " advance : Stable branch to next snapshot version"
  echo " rename  : Main branch to next series snapshot version"
  echo " release : Release version for pom.xml files and release README"
  echo " series  : Branch series used for documentation links"
  echo
  echo "Examples:"
  echo " $0 advance          (35.3-SNAPSHOT -> 35.4-SNAPSHOT)"
  echo " $0 advance 35.5     (35.3-SNAPSHOT -> 35.5-SNAPSHOT)"
  echo " $0 rename 37.0      (36.0-SNAPSHOT -> 37.0-SNAPSHOT)"
  echo " $0 release 36.0"
  echo " $0 release 35.3 stable"
  echo " $0 series stable    (latest -> stable)"
}

command=${1:-info}

case "$command:$#" in
  info:0|info:1|advance:1|advance:2|rename:2|release:2|release:3|series:2) ;;
  *) usage; exit 1 ;;
esac

. "$( cd "$( dirname "$0" )" && pwd )"/functions

cd `git rev-parse --show-toplevel`

current=`get_pom_version pom.xml`
current_series=`get_pom_property pom.xml series`

case "$command" in
  info)
    echo "geotools: $current"
    echo "series: $current_series"
    ;;
  advance)
    release=$2
    if [ -z $release ]; then
      snapshot=${current%-SNAPSHOT}
      if [[ ! "$snapshot" =~ ^[0-9]+\.[0-9]+$ ]]; then
        echo "Current version $current is not x.y-SNAPSHOT, specify the release"
        exit 1
      fi
      release=${snapshot%.*}.$(( ${snapshot##*.} + 1 ))
    fi
    echo "updating $current to $release-SNAPSHOT"
    update_snapshot_version $release
    ;;
  rename)
    echo "updating $current to $2-SNAPSHOT"
    update_snapshot_version $2
    ;;
  release)
    echo "releasing $current as $2"
    update_release_version $2 $3
    ;;
  series)
    echo "changing series $current_series to $2"
    update_series $2
    ;;
esac
