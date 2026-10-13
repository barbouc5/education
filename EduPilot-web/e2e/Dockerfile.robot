FROM marketsquare/robotframework-browser:18.9.1

WORKDIR /tests
COPY tests/ /tests/specs/
COPY resources/ /tests/resources/
COPY config/ /tests/config/
