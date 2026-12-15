package com.saicmotor.common;

import android.os.Bundle;
import android.os.Parcel;
import android.os.Parcelable;

/**
 * SAIC's command, as the A9 launcher sends it to SAIC apps (startService with extra "command"). The receiver reads it
 * with ITS OWN class of this exact name, in this field order (SystemUI's copy, SWI131: event, package, target type,
 * target state, bundle), so neither the name nor the order may change.
 */
public final class CommandParcelable implements Parcelable {
    public static final String EXTRA = "command";
    private final int event, targetType, targetState;
    private final String targetPackage;
    private final Bundle param;

    public CommandParcelable(int event, int targetType, String targetPackage) {
        this(event, targetType, targetPackage, -1, new Bundle());
    }

    public CommandParcelable(int event, int targetType, String targetPackage, int targetState) {
        this(event, targetType, targetPackage, targetState, new Bundle());
    }

    private CommandParcelable(int event, int targetType, String targetPackage, int targetState, Bundle param) {
        this.event = event;
        this.targetType = targetType;
        this.targetPackage = targetPackage;
        this.targetState = targetState;
        this.param = param;
    }

    @Override public void writeToParcel(Parcel dest, int flags) {
        dest.writeInt(event);
        dest.writeString(targetPackage);
        dest.writeInt(targetType);
        dest.writeInt(targetState);
        dest.writeBundle(param);
    }

    @Override public int describeContents() { return 0; }

    public static final Creator<CommandParcelable> CREATOR = new Creator<CommandParcelable>() {
        @Override public CommandParcelable createFromParcel(Parcel in) {
            int event = in.readInt();
            String pkg = in.readString();
            int type = in.readInt(), state = in.readInt();
            return new CommandParcelable(event, type, pkg, state, in.readBundle(CommandParcelable.class.getClassLoader()));
        }
        @Override public CommandParcelable[] newArray(int n) { return new CommandParcelable[n]; }
    };
}
