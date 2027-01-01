package com.example.meeting;

import org.webrtc.VideoTrack;

/** 一位参会者的状态。id 为空串表示自己。 */
final class Participant {
    final String id;
    String name;
    String status = "";
    boolean mic = true;
    boolean cam = true;
    boolean host;
    boolean admitted;
    VideoTrack track;
    VideoTile tile;

    Participant(String id, String name) {
        this.id = id;
        this.name = name;
    }
}
