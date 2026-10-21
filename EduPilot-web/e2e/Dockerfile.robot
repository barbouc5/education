FROM marketsquare/robotframework-browser:18.9.1

COPY --chmod=0555 tools/verify_robot_resources.py /opt/edupilot/verify_robot_resources.py

USER 1000:1000
WORKDIR /tests/specs