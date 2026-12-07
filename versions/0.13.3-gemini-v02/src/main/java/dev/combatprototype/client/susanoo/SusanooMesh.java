package dev.combatprototype.client.susanoo;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/** Rigid pieces and three sampled left-hand shapes exported from the v003 Blender asset. */
record SusanooMesh(Point shoulder, Point restWrist, Point grip, float upperLength, float forearmLength,
                   List<Piece> pieces) {
    static final String ASSET = "/assets/combatprototype/susanoo/susanoo_mesh.bin";
    record Point(float x, float y, float z) {}
    enum Section { CHEST, UPPER, ELBOW, FOREARM, HAND }
    record Piece(Section section, int tone, float[][] shapes, int[] triangles) {}

    static SusanooMesh read(InputStream source) throws IOException {
        if (source == null) throw new IOException("Missing " + ASSET);
        try (var data = new DataInputStream(new BufferedInputStream(source))) {
            if (data.readInt() != 0x43504247 || data.readUnsignedShort() != 1)
                throw new IOException("Unsupported Susanoo mesh format");
            int count = data.readUnsignedShort();
            if (count < 1 || count > 96) throw new IOException("Invalid number of bone pieces");
            Point shoulder = vector(data), wrist = vector(data), grip = vector(data);
            float upper = number(data), forearm = number(data);
            if (upper <= 0 || forearm <= 0) throw new IOException("Invalid arm reference length");

            var pieces = new ArrayList<Piece>(count);
            Section[] sections = Section.values();
            int budget = 0;
            for (int i = 0; i < count; i++) {
                int id = data.readUnsignedByte(), tone = data.readUnsignedByte();
                int vertices = data.readUnsignedShort(), triangles = data.readUnsignedShort();
                budget += triangles;
                if (id >= sections.length || tone > 3 || vertices < 3 || vertices > 4096 || triangles == 0 || budget > 9000)
                    throw new IOException("Bone piece outside the mesh budget");
                Section section = sections[id];
                float[][] shapes = new float[section == Section.HAND ? 3 : 1][vertices * 6];
                for (var shape : shapes) {
                    for (int j = 0; j < shape.length; j++) shape[j] = number(data);
                }
                int[] faces = new int[triangles * 3];
                for (int j = 0; j < faces.length; j++) {
                    faces[j] = data.readUnsignedShort();
                    if (faces[j] >= vertices) throw new IOException("Face references an invalid vertex");
                }
                pieces.add(new Piece(section, tone, shapes, faces));
            }
            if (data.read() != -1) throw new IOException("Unexpected data after the Susanoo mesh");
            return new SusanooMesh(shoulder, wrist, grip, upper, forearm, List.copyOf(pieces));
        }
    }

    private static Point vector(DataInputStream data) throws IOException {
        return new Point(number(data), number(data), number(data));
    }

    private static float number(DataInputStream data) throws IOException {
        float value = data.readFloat();
        if (!Float.isFinite(value) || Math.abs(value) > 16) throw new IOException("Invalid bone coordinate");
        return value;
    }
}
