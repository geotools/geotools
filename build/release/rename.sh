#!/bin/bash

# error out if any statements fail
set -e

function usage() {
  echo "$0 info"
  echo "$0 release <release> [<series>]"
  echo "$0 latest [<release>]"
  echo "$0 series <stable|maintenance|archive>"
  echo
  echo "Updates version references in the git checkout of the current directory,"
  echo "current version and series are read from pom.xml."
  echo
  echo " info    : Show current version and series"
  echo " release : Release version for pom.xml files and release README"
  echo " latest  : Main branch to next snapshot version"
  echo " series  : Branch series used for documentation links"
  echo
  echo "Examples:"
  echo " $0 release 36.0"
  echo " $0 release 35.3 stable"
  echo " $0 latest           (36.0-SNAPSHOT -> 37.0-SNAPSHOT)"
  echo " $0 latest 38.0      (36.0-SNAPSHOT -> 38.0-SNAPSHOT)"
  echo " $0 series stable    (latest -> stable)"
}

. "$( cd "$( dirname "$0" )" && pwd )"/functions

cd `git rev-parse --show-toplevel`

current=`get_pom_version pom.xml`
current_series=`get_pom_property pom.xml series`

case "$1" in
  info)
    echo "version: $current"
    echo "series: $current_series"
    ;;
  release)
    if [ -z $2 ] || [ ! -z $4 ]; then
      usage
      exit 1
    fi
    echo "releasing $current as $2"
    update_release_version $2 $3
    ;;
  latest)
    if [ ! -z $3 ]; then
      usage
      exit 1
    fi
    release=${2:-$(( ${current%%[.-]*} + 1 )).0}
    echo "renaming $current to $release-SNAPSHOT"
    update_snapshot_version $release
    ;;
  series)
    if [ -z $2 ] || [ ! -z $3 ]; then
      usage
      exit 1
    fi
    echo "changing series $current_series to $2"
    update_series $2
    ;;
  *)
    usage
    exit 1
    ;;
esac
