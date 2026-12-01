#!/bin/bash -e
docker version
docker pull mysql:$1

printf "\n\nStarting MySQL $1 container, this could take a while..."
# start the dockerized mysql instance (the container will be destroyed/removed on stopping)
# this container can be stopped using: docker stop geotools
docker run --rm -p 3306:3306 -e MYSQL_ROOT_PASSWORD=geotools --name geotools -h geotools -d mysql:$1

# the mysql docker images first run a temporary server without TCP to init the database,
# then restart it listening on 3306, so a query over TCP only works once the final server is up
printf "\nWaiting for MySQL $1 database to start up.... "
_WAIT=0
until docker exec geotools mysql -h127.0.0.1 -uroot -pgeotools -e 'SELECT 1' > /dev/null 2>&1
do
    if ((_WAIT > 300)); then
        printf "\nWaited 300 seconds for MySQL $1 database, giving up.\n\n"
        docker logs geotools
        exit 1
    fi
    printf " $_WAIT"
    sleep 5
    _WAIT=$((_WAIT+5))
done
printf "\nMySQL ready for connections\n\n"

# print logs
docker logs geotools
