package io.github.sami16kazah.openbf2;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Build;
import android.os.SystemClock;
import android.util.SparseArray;
import android.view.HapticFeedbackConstants;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Display;
import android.view.Gravity;
import android.view.Surface;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;

/**
 * Touch controls over the game picture. They follow what the player is doing, from the state GameActivity
 * polls every 50 ms (the control map, the HUD pointer mode and the player, weapon, seat and context words
 * documented in the engine's Menu/BF2HudManagerUpdate.cpp), and send BF2's default key bindings
 * (mods/bf2/Settings/Controls.con).
 * <ul>
 * <li>Menus: ESC and KEYS; every other touch falls through to SDL, which turns it into a left click.</li>
 * <li>HUD screens (spawn, commander and squad screens): a tap places the HUD pointer and clicks; ESC, YES,
 *     NO, KEYS, ENTER, R-CLICK, ZOOM +/- and CMDR sit in the side margins.</li>
 * <li>Playing: one layout per situation (on foot, skydiving, parachute, ladder, dead, land and sea seats,
 *     jet and helicopter pilots) on fixed slots whose labels change. The left thumb moves with a floating
 *     stick whose keys depend on the situation; the right side aims: a look drag on the infantry map, a
 *     rate stick in land and sea seats, a flight stick for pilots. MORE holds every rare key.</li>
 * </ul>
 * Every key and mouse button goes through one press engine: a press stays down at least the minimum hold,
 * the same key waits a short gap before it goes down again, and each finger owns what it pressed until it
 * lifts. Zoom, reload, the parachute, seats, weapon slots, entering and exiting are checked against the
 * published state and retried.
 */
public class FpsPad extends View {
    private static final int MODE_MENU = TouchLayout.MODE_MENU, MODE_HUD = TouchLayout.MODE_HUD,
            MODE_PLAY = TouchLayout.MODE_PLAY;
    /** Play situations, numbered as in the touch design (1 and 2 are the menu and HUD-screen modes). */
    private static final int FOOT = TouchLayout.FOOT, SKYDIVE = TouchLayout.SKYDIVE, CANOPY = TouchLayout.CANOPY,
            LADDER = TouchLayout.LADDER, DEAD = TouchLayout.DEAD, TANK = TouchLayout.TANK, CAR = TouchLayout.CAR,
            GUNNER = TouchLayout.GUNNER, PASSENGER = TouchLayout.PASSENGER, JET = TouchLayout.JET,
            HELI = TouchLayout.HELI, BOAT = TouchLayout.BOAT;

    /** What a control does. A_TAP and A_ON_LIFT send their key; A_ROSE holds Q or T; A_WHEEL scrolls. */
    // A_HOLD holds its key while the finger stays on it (voice chat: TALK B, LEADERS V); A_PEDAL holds W / S /
    // Shift through pedals(); A_CELL is a MORE action as a button
    private static final int A_NONE = 0, A_TAP = 1, A_KEYS = 2, A_FIRE = 3, A_LFIRE = 4, A_CHUTE = 5, A_AIM = 6,
            A_RMB = 7, A_LALT = 8, A_JUMP = 9, A_LETGO = 10, A_RELOAD = 11, A_CROUCH = 12, A_DUCK = 13,
            A_LOOK = 14, A_EXIT = 15, A_SEAT = 16, A_ENTER = 17, A_ON_LIFT = 18, A_ROSE = 19, A_WPN = 20,
            A_TAG = 21, A_MORE = 22, A_RCLICK = 23, A_WHEEL = 24, A_HOLD = 25, A_PEDAL = 26, A_CELL = 27;
    /** The mode a control belongs to. */
    private static final int G_MENU = 0, G_HUD = 1, G_PLAY = 2;
    /** What a finger is: nothing, a control, the left stick, a zone touch, the HUD pointer, a MORE cell. */
    private static final int T_IGNORE = 0, T_BUTTON = 1, T_STICK = 2, T_ZONE = 3, T_POINT = 4, T_CELL = 5,
            T_RLOOK = 6, T_DPAD = 7;
    /** What a finger's movement does. */
    private static final int D_NONE = 0, D_LOOK = 1, D_AIM = 2, D_FLIGHT = 3, D_ROSE = 4, D_CAM = 5, D_RLOOK = 6;
    /** The left stick's key maps. */
    private static final int SM_NONE = 0, SM_MOVE = 1, SM_FREE = 2, SM_GLIDE = 3, SM_CLIMB = 4, SM_DRIVE = 5,
            SM_JET = 6, SM_HELI = 7;
    private static final int LOCK_NONE = 0, LOCK_RUN = 1, LOCK_CRUISE = 2, LOCK_THR = 3;
    private static final String[] LOCK_LABELS = {"", "RUN", "CRUISE", "THR"};
    /** The stick's keys as bits. */
    private static final int K_W = 1, K_A = 2, K_S = 4, K_D = 8, K_SHIFT = 16;
    private static final int[] SECTOR_KEYS = {K_W, K_W | K_D, K_D, K_S | K_D, K_S, K_S | K_A, K_A, K_W | K_A};

    // Keys: Android key codes (SDL maps them to the PC keys BF2 binds) and the two mouse buttons.
    private static final int LMB = 256, RMB = 257, KEY_SLOTS = 258;
    private static final int KW = KeyEvent.KEYCODE_W, KA = KeyEvent.KEYCODE_A, KS = KeyEvent.KEYCODE_S,
            KD = KeyEvent.KEYCODE_D, KE = KeyEvent.KEYCODE_E, KF = KeyEvent.KEYCODE_F, KG = KeyEvent.KEYCODE_G,
            KQ = KeyEvent.KEYCODE_Q, KR = KeyEvent.KEYCODE_R, KT = KeyEvent.KEYCODE_T, KX = KeyEvent.KEYCODE_X,
            KZ = KeyEvent.KEYCODE_Z, KC = KeyEvent.KEYCODE_C, KM = KeyEvent.KEYCODE_M, KN = KeyEvent.KEYCODE_N,
            KJ = KeyEvent.KEYCODE_J, KK = KeyEvent.KEYCODE_K, KL = KeyEvent.KEYCODE_L,
            KB = KeyEvent.KEYCODE_B, KV = KeyEvent.KEYCODE_V,
            SHIFT = KeyEvent.KEYCODE_SHIFT_LEFT, CTRL = KeyEvent.KEYCODE_CTRL_LEFT, ALT = KeyEvent.KEYCODE_ALT_LEFT,
            SPACE = KeyEvent.KEYCODE_SPACE, TAB = KeyEvent.KEYCODE_TAB, ESC = KeyEvent.KEYCODE_ESCAPE,
            ENTER = KeyEvent.KEYCODE_ENTER, CAPS = KeyEvent.KEYCODE_CAPS_LOCK, INSERT = KeyEvent.KEYCODE_INSERT,
            PG_UP = KeyEvent.KEYCODE_PAGE_UP, PG_DN = KeyEvent.KEYCODE_PAGE_DOWN, GRAVE = KeyEvent.KEYCODE_GRAVE,
            UP = KeyEvent.KEYCODE_DPAD_UP, DOWN = KeyEvent.KEYCODE_DPAD_DOWN;
    /** Owners of a held key besides the fingers (bits 0-31 are the fingers' pointer ids). OWN_PEDAL is not a
     *  finger, so a pedal pressed again during its key's minimum hold goes on with the same press. */
    private static final long OWN_STICK = 1L << 32, OWN_LOCK = 1L << 33, OWN_CROUCH = 1L << 34,
            OWN_SCORE = 1L << 35, OWN_ROSE = 1L << 36, OWN_HUD = 1L << 37, OWN_ALT = 1L << 38, OWN_PAD = 1L << 39,
            OWN_PEDAL = 1L << 40, OWN_DPAD = 1L << 62;

    // Geometry: x is a fraction of the width, y and radii fractions of the height.
    private static final float ZONE_X = 0.45f, BAR_Y = 0.20f, TAP_MOVE = 0.025f;
    private static final float STICK_R = 0.15f, AIM_R = 0.14f, AIM_DEAD = 0.025f, AIM_SPAN = 0.115f, FLIGHT_R = 0.16f;
    /** Mouse counts per drag pixel at 100 % look speed on a 420 dpi (density 2.625) screen. */
    private static final float LOOK_SPEED = 0.55f;
    /** Mouse counts per engine tick that BF2 reads as input 1.0: the map's axis scale 0.03 x its mouse
     *  sensitivity (ControlMap.cpp, NativeMouseDevice.cpp): land and sea 1.0, jet 1.7, helicopter 3. */
    private static final float TICK_LAND = 33.3f, TICK_JET = 19.6f, TICK_HELI = 11.1f;

    private static final float[] PETAL_X = {0, 0.164f, 0.228f, 0.292f, 0.164f, 0.228f, 0.292f, 0.356f, 0.356f};
    private static final float[] PETAL_Y = {0, 0.354f, 0.354f, 0.354f, 0.506f, 0.506f, 0.506f, 0.354f, 0.506f};
    private static final String[] SLOT_NAMES = {"", "KNIFE", "PISTOL", "MAIN", "SPECIAL", "ITEM", "TOOL", "7", "8"};
    private static final String[] DIGITS = {"0", "1", "2", "3", "4", "5", "6", "7", "8", "9"};
    private static final String[] SEAT_LABELS = {"SEAT 1", "SEAT 2", "SEAT 3", "SEAT 4", "SEAT 5", "SEAT 6", "SEAT 7", "SEAT 8"};

    // The MORE drawer: 5 columns and 6 rows of pills.
    private static final float[] CELL_X = {0.09f, 0.165f, 0.24f, 0.315f, 0.39f};
    private static final float[] CELL_Y = {0.24f, 0.365f, 0.49f, 0.615f, 0.74f, 0.865f};
    // TouchLayout.CELL_NAMES follows these numbers
    private static final int CL_MENU = 1, CL_MAP = 2, CL_MAP_ZOOM = 3, CL_3D = 4, CL_SCORE = 5, CL_ALL = 6, CL_TEAM = 7,
            CL_SQUAD = 8, CL_KEYS = 9, CL_ENTER = 10, CL_CMDR = 11, CL_NEW_SQUAD = 12, CL_SQ_ROSE = 13, CL_YES = 14,
            CL_NO = 15, CL_NEXT = 16, CL_HORN = 17, CL_DROP = 18, CL_RELOAD = 19, CL_CONSOLE = 20, CL_RAMP_UP = 21,
            CL_RAMP_DOWN = 22, CL_EDIT = 23, CL_GYRO = 24, CL_SWIPE = 25, CL_SLOT = 30, CL_SEAT = 40;
    private static final String[] CELL_LABELS = {"", "MENU", "MAP", "MAP ZM", "3D MAP", "SCORE", "ALL", "TEAM", "SQUAD",
            "KEYS", "ENTER", "CMDR", "NEW SQD", "SQ ROSE", "YES", "NO", "NEXT", "HORN", "DROP", "RELOAD", "CONSOLE",
            "RAMP UP", "RAMP DN", "EDIT HUD", "GYRO", "SWIPE"};

    // ------------------------------------------------------------------------------------------------
    // Per-button settings (EDIT HUD+), gyroscope
    // ------------------------------------------------------------------------------------------------
    private static final String PREFS = "openbf2_fpspad";
    private static final String PREF_HUD = "hud.cfg";
    private static final int SHAPE_CIRCLE = 0, SHAPE_RECT = 1;
    /** Slide on a pressed control: SW_AUTO is the control's own default, SW_STATIC ignores the slide (the finger
     *  never turns the camera), SW_SWIPE turns the camera while the finger slides over the pressed control. */
    private static final int SW_AUTO = 0, SW_STATIC = 1, SW_SWIPE = 2;
    private static final int TRIG_HOLD = 0, TRIG_TOGGLE = 1;
    private static final float RECT_W = 1.5f, RECT_H = 0.8f;
    /** Latch owners of toggled controls (Key.owners bits 41-60; 61 when they run out). */
    private static final int LATCH_FIRST = 41, LATCH_LAST = 60;
    private static final long OWN_LATCH_SHARED = 1L << 61;
    /** Keys a control can be bound to (primary and second key). LMB / RMB are the mouse buttons. */
    private static final String[] BIND_NAMES = {"LMB", "RMB", "W", "A", "S", "D", "SPACE", "CTRL", "SHIFT", "ALT",
            "E", "F", "G", "Q", "R", "T", "X", "Z", "C", "V", "B", "M", "N", "J", "K", "L", "TAB", "ESC", "ENTER",
            "CAPS", "1", "2", "3", "4", "5", "6", "7", "8", "9"};
    private static final int[] BIND_CODES = {LMB, RMB, KW, KA, KS, KD, SPACE, CTRL, SHIFT, ALT,
            KE, KF, KG, KQ, KR, KT, KX, KZ, KC, KV, KB, KM, KN, KJ, KK, KL, TAB, ESC, ENTER,
            CAPS, KeyEvent.KEYCODE_1, KeyEvent.KEYCODE_2, KeyEvent.KEYCODE_3, KeyEvent.KEYCODE_4,
            KeyEvent.KEYCODE_5, KeyEvent.KEYCODE_6, KeyEvent.KEYCODE_7, KeyEvent.KEYCODE_8, KeyEvent.KEYCODE_9};

    /** Gyroscope: gyroMode 0 always, 1 only while aiming (AIM), 2 only while firing (FIRE). */
    static final int GYRO_ALWAYS = 0, GYRO_AIM = 1, GYRO_FIRE = 2;
    /** Left stick: the engage threshold (in stick radii) the dead zone slider is mapped onto, so 22 % changes nothing. */
    private static final float STICK_DZ0 = 0.22f;
    /** The smallest push (of the radius) the instant stick and the D-pad take: below it is finger jitter. */
    private static final float STICK_EDGE_MIN = 0.06f;
    /** Ceilings of the sensitivity sliders (all are smooth, logarithmic sliders from 0.1x). */
    private static final float GYRO_SENS_MAX = 25f, SWIPE_SENS_MAX = 20f, RLS_SENS_MAX = 60f;
    /** The situations of the touch design (the same list EDIT HUD works with) and the names the SWIPE panel shows. */
    private static final int[] SWIPE_SITS = {FOOT, SKYDIVE, CANOPY, LADDER, DEAD, TANK, CAR, GUNNER, PASSENGER, JET,
            HELI, BOAT};
    private static final String[] SWIPE_NAMES = {"ON FOOT", "SKYDIVE", "PARACHUTE", "LADDER", "DEAD / SPECTATOR",
            "TANK", "CAR", "GUNNER / STATIONARY", "PASSENGER", "JET", "HELICOPTER", "BOAT"};
    private static final int SWIPE_SLOTS = 32;
    /** The elements EDIT HUD+ edits besides the controls: the left stick, the 8-way D-pad and the right look stick. */
    private static final int E_LSTICK = 0, E_DPAD = 1, E_RLS = 2;
    private static final float DPAD_R = 0.15f, RLS_R = 0.13f;
    /** Right look stick: degrees per second at full deflection and 1.0x (counts follow GYRO_COUNTS_PER_DEG). */
    private static final float RLS_DEG_PER_S = 60f;
    /** UserCopy.src of a standalone Left Shift button (a copy has the id of the control it follows). */
    private static final String SHIFT_SRC = "@shift", MAP_SRC = "@map";
    private static final String[] GYRO_MODE_NAMES = {"ALWAYS", "AIM", "FIRE"};
    /** Mouse counts per degree of phone rotation at sensitivity 1.0 (tune here if the whole range feels off). */
    private static final float GYRO_COUNTS_PER_DEG = 10f;
    private static final float GYRO_RAD_TO_DEG = 57.29578f;
    /** Angular speed below this (rad/s) is sensor noise and drift. */
    private static final float GYRO_DEAD = 0.012f;

    /** The player's settings of one control, saved in SharedPreferences. */
    private static final class BtnCfg {
        float scale = 1f;         // size factor on top of the layout's size (0.5 - 2)
        int alpha = 100;          // percent of the launcher's opacity (10 - 100)
        int shape = SHAPE_CIRCLE;
        int swipeMode = SW_AUTO;
        int trigger = TRIG_HOLD;
        int key1;                 // 0: the control's own action, else a BIND_CODES key
        int key2;                 // 0: none, else a second key that goes down with the first (combo)
        boolean hidden;           // "deleted" base control (a user copy is really removed)

        boolean plain() {
            return scale == 1f && alpha == 100 && shape == SHAPE_CIRCLE && swipeMode == SW_AUTO
                    && trigger == TRIG_HOLD && key1 == 0 && key2 == 0 && !hidden;
        }

        BtnCfg copy() {
            BtnCfg c = new BtnCfg();
            c.scale = scale;
            c.alpha = alpha;
            c.shape = shape;
            c.swipeMode = swipeMode;
            c.trigger = trigger;
            c.key1 = key1;
            c.key2 = key2;
            return c;
        }

        JSONObject json() throws JSONException {
            JSONObject o = new JSONObject();
            o.put("s", (double) scale);
            o.put("a", alpha);
            o.put("sh", shape);
            o.put("sw", swipeMode);
            o.put("tr", trigger);
            o.put("k1", key1);
            o.put("k2", key2);
            o.put("h", hidden);
            return o;
        }

        static BtnCfg from(JSONObject o) {
            BtnCfg c = new BtnCfg();
            c.scale = Math.max(0.5f, Math.min(2f, (float) o.optDouble("s", 1.0)));
            c.alpha = Math.max(10, Math.min(100, o.optInt("a", 100)));
            c.shape = o.optInt("sh", 0) == SHAPE_RECT ? SHAPE_RECT : SHAPE_CIRCLE;
            int sw = o.optInt("sw", 0);
            c.swipeMode = sw == SW_STATIC || sw == SW_SWIPE ? sw : SW_AUTO;
            c.trigger = o.optInt("tr", 0) == TRIG_TOGGLE ? TRIG_TOGGLE : TRIG_HOLD;
            c.key1 = o.optInt("k1", 0);
            c.key2 = o.optInt("k2", 0);
            c.hidden = o.optBoolean("h", false);
            return c;
        }
    }

    /** A control the player duplicated: it follows its source control's action and has its own place and settings. */
    private static final class UserCopy {
        String uid, src;
        float x, y;               // centre, fractions of the width and the height
    }

    // One-time tips (Control hints), remembered in TouchSettings.tips.
    private static final int TIP_SPOT = 1, TIP_CROUCH = 2, TIP_MAP = 4, TIP_LOCK = 8;

    /** A key or mouse button as the game sees it. */
    private static final class Key {
        final int code;
        long owners;              // who wants it down: bit n = the finger with pointer id n, plus OWN_*
        boolean sent;             // down as far as the game knows
        long downAt, upAt = -100000;
        long notBefore;           // a delayed down waits for this time
        boolean queued;           // one more press waits for its turn
        long queuedHold;          // its length when longer than the minimum hold
        long tapUntil;            // the running press ends then (0: none)
        long fresh;               // fingers that pressed while only a tap's minimum hold kept it down: they
                                  // get their own press after the key has been up (every tap counts)
        Key(int code) { this.code = code; }
        boolean busy() { return sent || queued || owners != 0 || tapUntil != 0 || fresh != 0; }
    }

    /** A control at a fixed place; what it does, its label and its size follow the situation. The player's
     *  levels (EDIT HUD) can move, resize or hide it, copy it, or add a MORE action as one. */
    private static final class Btn {
        final String id;          // its name in touch-layout.txt; null: not customizable
        final int group;          // G_MENU, G_HUD or G_PLAY: the mode it belongs to
        final float fx, fy;       // default centre, fractions of the width and the height (a copy's or added
                                  // button's: its base place)
        final boolean linger;     // a context control: it hides only 400 ms after its condition clears
        float px, py, size = 1f;  // the levels' centre and radius factor: fx, fy and 1 when nothing is set
        boolean tierHide;         // the levels hide it here (applied to off when no finger holds it)
        boolean off;              // hidden by the player: not drawn, not hit; act still follows the situation
        boolean on = true;        // a copy or added button the current levels have
        Btn src;                  // a copy: the control it follows
        Btn[] copies = NO_BTNS;
        int cell;                 // an added button: its MORE cell (CL_*)
        float x, y, r;            // centre and radius in pixels
        int act, key;
        String label = "";
        float fr;                 // radius, fraction of the height, before the size setting
        int fingers;              // while a finger is on it, it is neither removed nor relabelled
        long seen;                // the last time its condition held
        BtnCfg cfg;               // the player's settings (null: all defaults)
        String userSrc, userLabel; // a standalone key button: its kind, and its caption
        float userFr = 0.05f;      // ... its size (a fraction of the height)
        boolean userVeh;           // ... shown only while the player sits in a vehicle
        int userAct, userKey;      // ... and what it does (A_TAP / A_HOLD) and the key it sends
        String uid;               // a duplicate's name (its id is null)
        long latchOwner;          // TOGGLE: the owner bit that holds its keys while it is latched (0: not latched)
        int[] latchKeys;
        Btn(String id, int group, float fx, float fy, boolean linger) {
            this.id = id;
            this.group = group;
            this.fx = fx;
            this.fy = fy;
            this.linger = linger;
            px = fx;
            py = fy;
        }
    }
    private static final Btn[] NO_BTNS = new Btn[0];

    /** One finger on the screen. */
    private static final class Track {
        int id, kind, drag;
        long owner;               // its bit in Key.owners
        Btn btn;                  // the control it pressed (still counted there until the lift)
        int act, key;             // that control's action and key at the touch-down
        float x0, y0, x, y, lx, ly, ax, ay;   // down point, now, previous move, stick anchor
        float travel;             // the farthest it moved from the down point
        long t0, holdUntil;
        boolean stale;            // the situation changed under it: its lift does nothing more
        boolean done;             // its hold action happened (exit, fan, seat chips, prone)
        boolean passed;           // a tap-on-lift control that became the zone's own touch
        boolean zoomedAtDown;     // AIM: the weapon was zoomed when it went down
        boolean fireCut;          // FIRE let go of LMB for a reload and presses again after it
        float bufX, bufY;         // rose steering that waits for the rose to open
        float pendX, pendY;       // a ground vehicle's swipe of this frame (counts), flushed and cut by sticks()
        boolean heldBack;         // it went down while the rose hid the controls: it acts when the rose goes
        boolean slideAims;        // its slide aims: set at the touch-down, kept by rezone
        boolean dpad;             // it also drives the D-pad (alone as T_DPAD, or on the left stick's touch)
        float dax, day;           // the D-pad's centre for this touch
        int dsec = -1;            // the D-pad sector it holds (-1: the dead zone)
    }

    private final TouchSettings settings;
    private final float density, scale;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), ring = new Paint(Paint.ANTI_ALIAS_FLAG),
            text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Key[] keys = new Key[KEY_SLOTS];
    private final List<Key> keyList = new ArrayList<>();
    private final SparseArray<Track> tracks = new SparseArray<>();
    private final int[] maxRounds = new int[16];
    private float w, h;
    private long now;
    private int mouseMask;

    // what GameActivity reports each poll
    private int controlMap, hudMode = -1, pw, ww, sw, cw;
    private boolean inGame;

    // the situation
    private int mode = MODE_MENU, sit, pendingSit, pendingCount;
    private boolean roseOpen, roseOverlay, questionShown;
    private long roseFreeSince, questionSeen, lastPoll, ghostUntil;
    private float fps = 30f;
    private long fpsT0;
    private int fpsC0;

    // controls state
    private long skydiveSince;
    private boolean drawerOpen, scoreLatched, crouchLatch, rclickArmed, sprintBlocked;
    private int lock = LOCK_NONE;
    private Track stick, fanTrack, chipsTrack;
    private int stickMask, sector = -1;
    // a rose pick after the lift: Q / T held by OWN_ROSE, then one LMB click on the item (see roseLift)
    private static final int ROSE_IDLE = 0, ROSE_WAIT = 1, ROSE_CLICK = 2, ROSE_LET_GO = 3;
    private static final long ROSE_SETTLE = 100;          // BF2 moves its pointer on the next input ticks
    private int roseWaitKey, roseStep;
    private long roseAt, keyboardAt, secondTickAt;
    private float roseBufX, roseBufY;
    private boolean wakeHeldBack;
    private long carryAt;
    private float carryDx, carryDy;
    private int carryDrag;
    private float restX, restY;
    /** Most mouse counts a ground vehicle's swipe may send per frame (at turret 100 %); what is above is dropped, not
     *  buffered. Ground vehicles and turrets only: tanks, APCs, AA, cars, boats, gunners, emplacements. */
    float maxVehicleSwipeDelta = TICK_LAND;
    private static final float VEH_CAP_MIN = 5f, VEH_CAP_MAX = 300f;
    private long lastStick;
    private int hudBtn;
    private boolean hudPressed, hudLifted;
    private long hudPressAt;
    // the HUD screens' finger (orders on the commander and squad maps): a tap clicks at its lift; a slide aims
    // with the pointer above the finger and clicks at the lift; a still hold right-clicks (the order menu),
    // after which a slide and lift picks an order
    private Track hudTrack;
    private boolean hudRight, hudAiming, hudLong;
    private long hudDownAt;
    private static final long HUD_LONG_MS = 500;
    private static final float HUD_AIM_OFFSET = 0.08f;
    private boolean serviceQueued;
    private String tipText;
    private long tipUntil;

    // smart actions and checks
    private boolean zoomed, aimWish, wasReloading, reloadReq, backstopFired;
    private int aimPresses, aimSlot, zoomSlot = -1, lastPolledSlot = -1, curSlot, prevSlot, reloadSlot, reloadPresses;
    private long aimSince, aimClearMs, lastSmartRmb, lastFirePress, reloadSince, reloadNext, emptySince;
    private int chuteState, chutePresses;
    private long chuteArmedAt, chuteCheckAt;
    private static final int E_ENTER = 1, E_EXIT = 2;
    private int eCheck, eTries, eSeat, seatCheck = -1, seatTries, slotCheck, slotTries;
    private long eAt, seatAt, slotAt;

    // the controls: menus, HUD screens, the play layout (top bar, right cluster, pocket, left thumb), each with its
    // name in touch-layout.txt (TouchLayout.CONTROLS)
    private final Btn mEsc = new Btn("m.esc", G_MENU, 0.065f, 0.09f, false),
            mKeys = new Btn("m.keys", G_MENU, 0.935f, 0.09f, false);
    private final Btn hEsc = new Btn("h.esc", G_HUD, 0.065f, 0.10f, false),
            hYes = new Btn("h.yes", G_HUD, 0.065f, 0.30f, false), hNo = new Btn("h.no", G_HUD, 0.065f, 0.44f, false),
            hKeys = new Btn("h.keys", G_HUD, 0.065f, 0.58f, false),
            hEnter = new Btn("h.enter", G_HUD, 0.935f, 0.10f, false),
            hRclick = new Btn("h.rclick", G_HUD, 0.935f, 0.24f, false),
            hZoomIn = new Btn("h.zoom", G_HUD, 0.935f, 0.38f, false),
            hZoomOut = new Btn(null, G_HUD, 0.935f, 0.58f, false),       // never shown, so not customizable
            hCmdr = new Btn("h.cmdr", G_HUD, 0.935f, 0.52f, false),
            hTalk = new Btn("h.talk", G_HUD, 0.065f, 0.72f, false),
            // the map pad: arrows move a zoomed squad or commander map (an engine addition, Bf2MenuMapNode)
            hUp = new Btn("h.up", G_HUD, 0.885f, 0.66f, false),
            hLeftArrow = new Btn("h.left", G_HUD, 0.835f, 0.76f, false),
            hRightArrow = new Btn("h.right", G_HUD, 0.935f, 0.76f, false),
            hDown = new Btn("h.down", G_HUD, 0.885f, 0.86f, false);
    private final Btn bMore = new Btn("more", G_PLAY, 0.065f, 0.085f, false),
            bOrders = new Btn("orders", G_PLAY, 0.15f, 0.085f, false),
            bCmdr = new Btn("cmdr", G_PLAY, 0.235f, 0.085f, false),
            bTalk = new Btn("talk", G_PLAY, 0.32f, 0.085f, false),
            bLeaders = new Btn("leaders", G_PLAY, 0.405f, 0.085f, false);
    private final Btn bFire = new Btn("fire", G_PLAY, 0.82f, 0.62f, false),
            bRmb = new Btn("rmb", G_PLAY, 0.928f, 0.465f, false), bJump = new Btn("jump", G_PLAY, 0.93f, 0.725f, true),
            bReload = new Btn("reload", G_PLAY, 0.715f, 0.80f, true),
            bLow = new Btn("low", G_PLAY, 0.81f, 0.885f, false),
            bCorner = new Btn("exit", G_PLAY, 0.93f, 0.865f, false),
            bSeat = new Btn("seat", G_PLAY, 0.745f, 0.065f, true),
            bCam = new Btn("cam", G_PLAY, 0.745f, 0.195f, true), bSpot = new Btn("spot", G_PLAY, 0.745f, 0.345f, false),
            bEnter = new Btn("enter", G_PLAY, 0.69f, 0.47f, true);
    private final Btn bUpper = new Btn("upper", G_PLAY, 0.09f, 0.43f, true),
            bLeft = new Btn("left", G_PLAY, 0.15f, 0.68f, false), bTag = new Btn("tag", G_PLAY, 0.09f, 0.86f, false);
    private final Btn bYes = new Btn("yes", G_PLAY, 0.44f, 0.27f, false),
            bNo = new Btn("no", G_PLAY, 0.56f, 0.27f, false);
    // pedal mode: GAS and BRAKE in land vehicles and boats; THR+ / UP, THR- / DOWN and AB for pilots
    private final Btn bGas = new Btn("gas", G_PLAY, 0.81f, 0.885f, false),
            bBrake = new Btn("brake", G_PLAY, 0.62f, 0.88f, false),
            bThrUp = new Btn("thrup", G_PLAY, 0.715f, 0.80f, false),
            bThrDown = new Btn("thrdown", G_PLAY, 0.62f, 0.88f, false),
            bBoost = new Btn("boost", G_PLAY, 0.62f, 0.70f, false);
    // new controls are appended, so the draw order and hit ties of the others never change; all is base, then the
    // copies and the added buttons (buildCustom); a copy is in no group array: its control forwards every call
    private final Btn[] base = {mEsc, mKeys, hEsc, hYes, hNo, hKeys, hEnter, hRclick, hZoomIn, hZoomOut, hCmdr, hTalk,
            hUp, hLeftArrow, hRightArrow, hDown,
            bMore, bOrders, bCmdr, bTalk, bLeaders, bFire, bRmb, bJump, bReload, bLow, bCorner, bSeat, bCam, bSpot, bEnter,
            bUpper, bLeft, bTag, bYes, bNo, bGas, bBrake, bThrUp, bThrDown, bBoost};
    private Btn[] all = base;
    private final Btn[] menuButtons = {mEsc, mKeys};
    private final Btn[] hudButtons = {hEsc, hYes, hNo, hKeys, hEnter, hRclick, hZoomIn, hZoomOut, hCmdr, hTalk,
            hUp, hLeftArrow, hRightArrow, hDown};
    private final Btn[] playBase = {bMore, bOrders, bCmdr, bTalk, bLeaders, bFire, bRmb, bJump, bReload, bLow, bCorner,
            bSeat, bCam, bSpot, bEnter, bUpper, bLeft, bTag, bYes, bNo, bGas, bBrake, bThrUp, bThrDown, bBoost};
    private Btn[] playButtons = playBase;          // playBase, then the added buttons
    private Btn[] extras = NO_BTNS;                // the added buttons
    private final Btn[] cluster = {bFire, bRmb, bJump, bReload, bLow, bCorner, bSeat, bCam, bSpot, bEnter,
            bUpper, bLeft, bTag, bGas, bBrake, bThrUp, bThrDown, bBoost};

    // the levels the player set with EDIT HUD (files/touch-layout.txt; TouchLayout)
    private final File layoutFile;
    private TouchLayout model;                     // the saved layout
    private final HashMap<String, Btn> byId = new HashMap<>();   // base controls by id
    private String[] chain;                        // the current context's levels, general first
    private int chainSig = -1;                     // the context code chain was built for
    private int tierPedals = -1;                   // the levels' pedal option: -1 none, 0 off, 1 on
    private boolean pedalMode;                     // the pedals replace the stick's W / S (and the jet's Shift)
    private float pedalClimb;                      // a helicopter's climb push from UP / DOWN with altitude hold
    private int pedalWaits;                        // K_* bits: a quick pedal press that still waits for its gap
    private final List<Rect> exclusion = new ArrayList<>();   // the gesture-exclusion rects last set
    private LayoutEditor editor;                   // EDIT HUD while it is open
    private boolean backToEditor;                  // the Back press that is down went to the editor

    // per-button settings and EDIT HUD+ (the properties editor over the live controls)
    private final SharedPreferences prefs;
    private final HashMap<String, BtnCfg> cfgs = new HashMap<>();   // by control id, or a duplicate's uid
    private final List<UserCopy> userCopies = new ArrayList<>();
    private int nextUid = 1;
    private long latchUsed;                        // owner bits in use by latched controls
    private boolean propsMode, backToProps;
    private Btn propsSel;
    private PopupWindow propsPopup, gyroPopup, swipePopup;
    private int propsElem = -1, propsElemDown = -1;     // the element (E_*) selected / pressed in EDIT HUD+
    private boolean propsElemCycle;                    // a tap on layered elements goes to the next layer

    // the left stick (Fixed / Floating, dead zone, sprint threshold, look), saved in SharedPreferences
    boolean stickFixed;                                // false: floating, the base appears where the thumb lands
    float stickRadius = 1f, stickKnob = 1f;            // factors on the ring and on the cap
    int stickAlphaPct = 100;                           // percent of the launcher's opacity
    int stickDeadPct = 0;                              // dead zone, percent of the radius (0: any push counts)
    boolean stickInstant = true;                       // past the edge the output is full at once (digital, like keys)
    private boolean stickLive;                         // the instant stick is pushed past its edge
    int stickSprintPct = 95;                           // deflection that holds Shift (foot) / afterburner (jet)
    boolean stickCircleOnly;                           // true: only a touch inside the ring takes the stick
    float stickHomeX = 0.17f, stickHomeY = 0.70f;      // the ring's own place (fixed) / where it is shown (floating)

    boolean stickAutoSprint, stickAutoLock;            // off: the stick never holds Shift or latches W (RUN / CRUISE / THR)

    // the 8-way D-pad: an analog-style pad that holds W/A/S/D (two at the diagonals), alone or on the left stick
    boolean dpadOn, dpadShared = true, dpadFloat;
    float dpadHomeX = 0.17f, dpadHomeY = 0.70f, dpadRadius = 1f;
    int dpadAlphaPct = 100, dpadDeadPct = 0, dpadDiagDeg = 45;
    private Track dpadTrack;
    private int dpadMask;

    // the right look stick: while it is pushed the view turns on, faster the farther it is pushed
    boolean rlsOn;
    float rlsHomeX = 0.83f, rlsHomeY = 0.62f, rlsRadius = 1f, rlsSensX = 4f, rlsSensY = 4f;
    int rlsAlphaPct = 100, rlsDeadPct = 8;
    private Track rlsTrack;
    private Btn[] userKeys = NO_BTNS;                  // the player's Left Shift buttons

    // touch look / aim sensitivity per situation (1.0 = the launcher's setting), applied at once
    private final float[] swipeSensX = new float[SWIPE_SLOTS], swipeSensY = new float[SWIPE_SLOTS];
    private boolean swipeAuto = true;                  // the panel follows the situation the player is in
    private int swipeCat;                              // the situation the panel edits when it is not automatic
    private int propsPointer = -1, propsBarHit = -1;
    private Btn propsDown;
    private boolean propsDragging;
    private float propsPx, propsPy;

    // gyroscope (Sensor.TYPE_GYROSCOPE): the settings are saved in SharedPreferences
    boolean gyroEnabled;
    float gyroSensitivityX = 1f, gyroSensitivityY = 1f;
    boolean gyroInvertY;
    int gyroMode = GYRO_ALWAYS;
    private final SensorManager sensorManager;
    private final Sensor gyroSensor;
    private boolean gyroRegistered, viewAttached, windowFocused = true, windowShown = true, sensorsPaused;
    private long gyroLastTs, rotationAt;
    private int displayRotation = Surface.ROTATION_90;
    private float gyroRestX, gyroRestY;
    private float gyroPendX, gyroPendY;                // the gyroscope's counts for a ground vehicle, cut per frame in sticks()
    private final SensorEventListener gyroListener = new SensorEventListener() {
        @Override
        public void onSensorChanged(SensorEvent ev) { gyroEvent(ev); }

        @Override
        public void onAccuracyChanged(Sensor sensor, int accuracy) { }
    };

    public FpsPad(Context c) {
        super(c);
        prefs = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        sensorManager = (SensorManager) c.getSystemService(Context.SENSOR_SERVICE);
        gyroSensor = sensorManager != null ? sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE) : null;
        loadHudConfig();
        ensureMapButton();
        ensureFKeys();
        settings = TouchSettings.load(c);
        density = c.getResources().getDisplayMetrics().density;
        scale = settings.size / 100f;
        // read fresh: each game is a new process, and only the game's EDIT HUD writes the file
        layoutFile = new File(c.getFilesDir(), TouchLayout.FILE);
        model = TouchLayout.load(layoutFile);
        for (Btn b : base) if (b.id != null) byId.put(b.id, b);
        buildCustom();
        if (!"none".equals(model.note()))
            GameActivity.log("[touch] layout file: " + model.note() + ", " + model.summary());
        fill.setStyle(Paint.Style.FILL);
        ring.setStyle(Paint.Style.STROKE);
        text.setTextAlign(Paint.Align.CENTER);
        text.setFakeBoldText(true);
        setHapticFeedbackEnabled(true);
    }

    @Override
    protected void onSizeChanged(int nw, int nh, int ow, int oh) {
        w = nw;
        h = nh;
        displayRotation = currentRotation();             // the gyroscope's axes follow the screen
        dismissPopups();
        for (Btn b : all) placeOne(b);
        ring.setStrokeWidth(Math.max(2f, 0.004f * h));
        updateExclusion(true);
        now = SystemClock.uptimeMillis();
        releaseAll(false);
        layout();
        if (editor != null) editor.sizeChanged();
        invalidate();
    }

    /** Both thumb areas are excluded from the back gesture, so a thumb landing near the edge is not held back for
     *  the gesture check (the system honours at most 200 dp per edge), and so is the edge strip under a control
     *  the player moved there. force: set them even when they did not change (a new size). */
    private void updateExclusion(boolean force) {
        if (Build.VERSION.SDK_INT < 29 || w <= 0) return;
        float most = 200f * density;
        int nw = (int) w;
        List<Rect> rects = new ArrayList<>();
        rects.add(new Rect(0, (int) (0.50f * h), (int) (0.06f * w), (int) Math.min(0.987f * h, 0.50f * h + most)));
        rects.add(new Rect((int) (0.94f * w), (int) (0.41f * h), nw, (int) Math.min(0.897f * h, 0.41f * h + most)));
        for (Btn b : all) {
            if (b.id == null || !b.on || b.tierHide || !customised(b)) continue;
            // the touch circle of the largest label it can get (CHUTE), at its level's size
            float x = b.px * w, y = b.py * h, reach = 1.3f * 0.13f * h * scale * b.size;
            int top = (int) Math.max(0, y - reach), bottom = (int) Math.min(h, y + reach);
            if (x - reach < 0.06f * w) rects.add(new Rect(0, top, (int) (0.06f * w), bottom));
            if (x + reach > 0.94f * w) rects.add(new Rect((int) (0.94f * w), top, nw, bottom));
        }
        if (!force && rects.equals(exclusion)) return;
        exclusion.clear();
        exclusion.addAll(rects);
        setSystemGestureExclusionRects(rects);
    }

    // the state the engine publishes
    /** The engine's control map: 0 infantry, 1 land, 2 jet, 3 helicopter, 4 sea. */
    void setControlMap(int map) { controlMap = map; }

    /** The HUD pointer: -1 off, else the HUD mode it is up in (1 spawn screen, 15 commander, 3-8/30/31 roses). */
    void setHud(int mode) { hudMode = mode; }

    /** The player, weapon, seat and context words (bit layouts: engine Menu/BF2HudManagerUpdate.cpp). */
    // helicopter tilt mode: the attitude the engine publishes (tenths of a degree; 0x80008000 = no vehicle),
    // its rate (deg/s, smoothed), and the per-axis direction check
    private boolean attValid, tiltGaveUp;
    private float attPitch, attRoll, attPitchRate, attRollRate;
    private long attAt;
    // pitch: mouse down lowers a helicopter's nose (flown on the phone, 2026-12-02); every helicopter wires
    // PIPitch / PIRoll to its rotor heads the same way
    private static final float tiltSignP = -1f, tiltSignR = 1f;
    private long heliLogAt;
    private float heliClimbWant;
    // altitude hold: the vehicle's height (m), its vertical speed (m/s, smoothed), the left stick's climb push
    private boolean heightValid, altHeld;
    private float heightM, vSpeed, heliClimb;
    private long heightAt;

    void setHeight(int dm) {
        long t = SystemClock.uptimeMillis();
        if (dm == Integer.MIN_VALUE) {
            heightValid = false;
            return;
        }
        float y = dm / 10f;
        float dt = (t - heightAt) / 1000f;
        if (heightValid && dt > 0.01f && dt < 0.5f) vSpeed += ((y - heightM) / dt - vSpeed) * 0.5f;
        else vSpeed = 0;
        heightM = y;
        heightAt = t;
        heightValid = true;
    }

    void setAttitude(int a) {
        long t = SystemClock.uptimeMillis();
        if (a == 0x80008000) {
            attValid = false;
            return;
        }
        float p = (short) (a & 0xffff) / 10f, r = (short) (a >> 16) / 10f;
        float dt = (t - attAt) / 1000f;
        if (attValid && dt > 0.01f && dt < 0.5f) {
            attPitchRate += ((p - attPitch) / dt - attPitchRate) * 0.5f;
            attRollRate += ((r - attRoll) / dt - attRollRate) * 0.5f;
        } else {
            attPitchRate = attRollRate = 0;
        }
        attPitch = p;
        attRoll = r;
        attAt = t;
        attValid = true;
    }

    void setState(int player, int weapon, int seats, int context) {
        pw = player;
        ww = weapon;
        sw = seats;
        cw = context;
    }

    /** Whether the game holds the mouse. GameActivity calls this last in each poll, so the controls follow
     *  the whole new state here. */
    void setPlaying(boolean playing) {
        inGame = playing;
        poll();
    }

    private static boolean bit(int word, int n) { return (word >>> n & 1) != 0; }
    private static boolean isRose(int m) { return (m >= 3 && m <= 8) || m == 30 || m == 31; }
    private int kind() { return pw & 7; }
    private int seat() { return (pw >>> 16) & 15; }
    private int slot() { return (ww >>> 24) & 15; }
    private int rounds() { return (ww >>> 8) & 255; }
    private int pose() { return (cw >>> 14) & 3; }
    private boolean alive() { return bit(pw, 3) && !bit(pw, 4); }
    private boolean air() { int cat = (pw >>> 24) & 7; return cat == 2 || cat == 3; }
    /** Seat i exists, nobody sits in it, and it is not ours. */
    private boolean free(int i) { return bit(sw, i) && !bit(sw, 8 + i) && i != seat(); }

    private int nextFreeSeat() {
        for (int k = 1; k <= 8; k++) {
            int i = (seat() + k) % 8;
            if (free(i)) return i;
        }
        return -1;
    }

    private int itemsCarried() {
        int n = 0;
        for (int s = 1; s <= 8; s++) if (bit(cw, s)) n++;
        return n;
    }

    /** The weapon word is the soldier's own hand weapon. */
    private boolean soldierWeapon() {
        int k = kind();
        return k == 2 || k == 4 || k == 5 || (k == 3 && bit(pw, 8));
    }

    /** Situations with the soldier's gun in hand: smart RELOAD, the reload backstop, FIRE letting go for reloads. */
    private boolean handGun() { return sit == FOOT || sit == CANOPY || sit == LADDER || sit == PASSENGER; }

    private int situation() { return TouchLayout.situation(pw, cw, controlMap); }

    /** Engine frames per second from the seat word's frame counter (bits 16-31), over about half a second;
     *  30 while the counter stands still. */
    private void measureFps() {
        int frames = (sw >>> 16) & 0xffff;
        if (fpsT0 == 0) {
            fpsT0 = now;
            fpsC0 = frames;
            return;
        }
        long dt = now - fpsT0;
        if (dt < 500) return;
        int df = (frames - fpsC0) & 0xffff;
        fps = df == 0 ? 30f : Math.max(10f, Math.min(60f, df * 1000f / dt));
        fpsT0 = now;
        fpsC0 = frames;
    }

    /** A press shorter than one engine tick is dropped by BF2: the minimum hold covers at least two frames. */
    private long minHold() { return Math.max(settings.minPress, (long) Math.ceil(2000f / fps)); }

    private long gapOf(Key k) {
        long gap = Math.max(70, (long) Math.ceil(1000f / fps));
        // BF2 reads a double tap of W within 0.2 s as AltSprint (a jet's afterburner): a quick THR+ re-press too
        if (k.code == KW && (sit == FOOT || (sit == JET && pedalMode))) gap = Math.max(gap, 220);
        return gap;
    }

    /** The smart AIM's quiet time after an RMB release: the 0.05-0.2 s zoom delay, one poll and two frames. */
    private long aimQuiet() { return Math.max(350, 270 + (long) (2000f / fps)); }

    private void poll() {
        now = SystemClock.uptimeMillis();
        measureFps();
        // EDIT HUD: nothing of play runs (situations, smart checks, the reload backstop, tips, layout); the service
        // presses nothing, only tilt mode keeps levelling a helicopter with mouse moves
        if (editor != null) {
            lastPoll = now;
            editor.livePoll();
            service();
            return;
        }
        // HUD mode 0 with the pointer on is the game HUD itself (an attack helicopter's co-gunner keeps it
        // on); it is a clickable screen only while the scoreboard is held open
        boolean screen = (hudMode > 0 || (hudMode == 0 && scoreLatched)) && !isRose(hudMode);
        int target = !inGame ? MODE_MENU : screen ? MODE_HUD : MODE_PLAY;
        if (target != mode) {
            // menus and HUD screens release everything; play starts fresh
            releaseAll(false);
            mode = target;
            sit = 0;
            pendingSit = 0;
        }
        if (mode == MODE_PLAY) {
            weaponPoll();
            checksPoll();
            int s = situation();
            if (sit == 0) {
                changeSituation(s);
            } else if (s == sit) {
                pendingSit = 0;
            } else if (s == DEAD) {
                changeSituation(s);              // death cannot wait
            } else if (s == SKYDIVE) {
                // the engine flags any fall faster than 10 m/s; a real dive lasts, a roof jump does not
                if (pendingSit != SKYDIVE) { pendingSit = SKYDIVE; pendingCount = 1; skydiveSince = now; }
                else if (now - skydiveSince >= 400) changeSituation(s);
            } else if (s == pendingSit) {
                if (++pendingCount >= 2) changeSituation(s);
            } else {
                pendingSit = s;                  // a seat swap reads 'on foot' for one poll
                pendingCount = 1;
            }
            // the levels follow only words that agree with the situation (not that one 'on foot' poll); a role
            // or seat can change without a new situation
            if (s == sit) updateChain();
            aimPoll();
            backstopPoll();
            overlays();
            tips();
        } else {
            roseOpen = roseOverlay = questionShown = false;
            updateChain();
        }
        layout();
        if (wakeHeldBack) {
            wakeHeldBack = false;
            if (mode == MODE_PLAY && !roseOverlay) wakeTouches();
        }
        lastPoll = now;
        service();
        invalidate();
    }

    /** A new situation: whatever no finger holds goes up and every pending wish is dropped. */
    private static final String[] SIT_NAMES = {"none", "1", "2", "foot", "skydive", "canopy", "ladder", "dead",
            "tank", "car", "gunner", "passenger", "jet", "helicopter", "boat"};

    private void changeSituation(int s) {
        if (s == HELI && sit != HELI) tiltGaveUp = false;
        // one line per seat change: which controls the seat got, and what the game said about it
        if (s >= 8 && s < SIT_NAMES.length)
            GameActivity.log("[touch] " + SIT_NAMES[s] + " controls: seat " + (seat() + 1) + " of " + ((pw >>> 20) & 15)
                    + ", control map " + controlMap + ", vehicle category " + ((pw >>> 24) & 7)
                    + ", weapons fire/alt/flares " + (bit(pw, 9) ? 1 : 0) + "/" + (bit(pw, 10) ? 1 : 0) + "/"
                    + (bit(pw, 11) ? 1 : 0) + ", hud mode " + hudMode);
        sit = s;
        pendingSit = 0;
        if (swipePopup != null && swipeAuto) post(this::showSwipePanel);   // the panel follows the vehicle
        clearLatches();
        unlock();
        setCrouchLatch(false);
        scoreUp();
        for (Key k : keyList) k.queued = false;
        cancelSmart();
        drawerOpen = false;
        fanTrack = null;
        chipsTrack = null;
        for (Btn b : all) {
            if (b.fingers == 0) {
                b.act = A_NONE;
                b.seen = 0;
            }
        }
        for (int i = 0; i < tracks.size(); i++) rezone(tracks.valueAt(i));
        updateChain();                           // the new situation's levels; pedal mode follows before the stick maps
        updatePedalMode();                       // also when the levels stay (one class, another kind of seat)
        pedals(false);                           // stale pedal fingers: W / S / Shift drop, no press waits for the new seat
        stickMap();
        ghostUntil = settings.hints ? now + 3000 : 0;
    }

    /** The levels of the current context; resolved again only when the context changes. */
    private void updateChain() {
        int sig = TouchLayout.contextCode(mode, hudMode, sit, pw, cw);
        if (sig == chainSig) return;
        chainSig = sig;
        chain = TouchLayout.chain(TouchLayout.contextKey(sig));
        applyLayout();
    }

    /** Resolves the current levels into every control. It writes only the levels' fields; place() applies them
     *  to the controls no finger holds, so a held control keeps its place, size and visibility until the lift. */
    private void applyLayout() {
        int placed = 0, sized = 0, hidden = 0, copies = 0, added = 0;
        for (Btn b : all) {
            if (b.id == null) continue;
            TouchLayout.Look l = model.resolve(chain, chain.length, b.id);
            b.px = l.hasPlace ? l.x : b.fx;
            b.py = l.hasPlace ? l.y : b.fy;
            b.size = l.size / 100f;                            // exactly 1f at 100
            b.tierHide = l.hide;
            if (b.src != null || b.cell != 0) {
                b.on = l.exists;
                if (b.on && b.src != null) copies++;
                else if (b.on) added++;
            } else if (b.px != b.fx || b.py != b.fy) {
                placed++;
            }
            if (b.size != 1f) sized++;
            if (b.tierHide) hidden++;
        }
        tierPedals = model.pedals(chain, chain.length);
        updatePedalMode();
        updateExclusion(false);
        if (!model.isEmpty() || pedalMode)
            GameActivity.log("[touch] layout " + chain[chain.length - 1] + ": " + placed + " placed, " + sized
                    + " sized, " + hidden + " hidden, " + copies + " copies, " + added + " added, pedals "
                    + (pedalMode ? "on" : "off"));
    }

    /** Pedal mode follows the levels' option, else the launcher's choice for the vehicle kind. */
    private void updatePedalMode() {
        boolean on = TouchLayout.drivable(sit) && (tierPedals >= 0 ? tierPedals == 1 : pedalDefault(sit));
        if (on == pedalMode) return;
        pedalMode = on;
        if (lock == LOCK_CRUISE || lock == LOCK_THR) unlock();
        // the stick's forward offset only steered: re-anchored, it does not walk or drive by itself
        if (!on && stick != null) {
            stick.ax = stick.x;
            stick.ay = stick.y;
            sector = -1;
        }
        stickMap();
        pedals(false);
        GameActivity.log("[touch] pedals " + (on ? "on" : "off") + " (" + TouchLayout.contextKey(chainSig) + ")");
    }

    /** The launcher's pedal choice for the situation's kind of vehicle (TouchSettings.pedals). */
    boolean pedalDefault(int s) { return (settings.pedals & TouchLayout.pedalFamily(s)) != 0; }

    /** The saved layout's copies and added buttons as controls: all is base, then the copies, then the added
     *  buttons. Only the constructor and the editor's exit call it, with no finger on any control, so no control
     *  ever leaves all while it is held. */
    private void buildCustom() {
        for (Btn b : base) b.copies = NO_BTNS;
        List<Btn> copies = new ArrayList<>(), added = new ArrayList<>();
        for (TouchLayout.Def d : model.allDefs()) {
            if (d.copy()) {
                Btn s = byId.get(d.source());
                if (s == null) continue;
                Btn c = new Btn(d.id, s.group, d.x, d.y, s.linger);
                c.src = s;
                c.on = false;                              // until the levels say it exists here
                s.copies = Arrays.copyOf(s.copies, s.copies.length + 1);
                s.copies[s.copies.length - 1] = c;
                copies.add(c);
            } else {
                int cl = TouchLayout.cellId(d.action());
                if (cl == 0) continue;
                Btn e = new Btn(d.id, G_PLAY, d.x, d.y, true);
                e.cell = cl;
                e.on = false;
                added.add(e);
            }
        }
        List<Btn> keyBtns = new ArrayList<>();
        for (UserCopy u : userCopies) {                    // the player's own duplicates (EDIT HUD+)
            if (SHIFT_SRC.equals(u.src) || MAP_SRC.equals(u.src) || fKeyIndex(u.src) >= 0) {   // a standalone key button
                Btn k = new Btn(null, G_PLAY, u.x, u.y, false);
                k.uid = u.uid;
                k.on = true;
                k.userSrc = u.src;
                if (MAP_SRC.equals(u.src)) {
                    k.userAct = A_TAP;                     // press and release: the key M, the big map
                    k.userKey = KM;
                    k.userLabel = "MAP";
                    k.userFr = 0.05f;
                } else if (fKeyIndex(u.src) >= 0) {
                    int fi = fKeyIndex(u.src);             // F1-F5: the seat itself, even one a bot holds
                    k.userAct = A_TAP;
                    k.userKey = KeyEvent.KEYCODE_F1 + fi;
                    k.userLabel = "F" + (fi + 1);
                    k.userFr = 0.036f;
                    k.userVeh = true;
                } else {
                    k.userAct = A_HOLD;                    // Hold or Toggle comes from its settings
                    k.userKey = SHIFT;
                    k.userLabel = "SHIFT";
                    k.userFr = 0.058f;
                }
                keyBtns.add(k);
                continue;
            }
            Btn s = byId.get(u.src);
            if (s == null) continue;
            Btn c = new Btn(null, s.group, u.x, u.y, s.linger);
            c.src = s;
            c.uid = u.uid;
            c.on = true;
            s.copies = Arrays.copyOf(s.copies, s.copies.length + 1);
            s.copies[s.copies.length - 1] = c;
            copies.add(c);
        }
        extras = added.toArray(NO_BTNS);
        userKeys = keyBtns.toArray(NO_BTNS);
        if (copies.isEmpty() && extras.length == 0 && keyBtns.isEmpty()) {
            all = base;
            playButtons = playBase;
            bindCfgs();
            return;
        }
        List<Btn> a = new ArrayList<>(Arrays.asList(base));
        a.addAll(copies);
        a.addAll(added);
        a.addAll(keyBtns);
        all = a.toArray(NO_BTNS);
        List<Btn> p = new ArrayList<>(Arrays.asList(playBase));
        p.addAll(added);
        p.addAll(keyBtns);
        playButtons = p.toArray(NO_BTNS);
        bindCfgs();
    }

    /** Smart wishes, retries and checks end. */
    private void cancelSmart() {
        aimWish = zoomed;
        aimPresses = 0;
        reloadReq = false;
        chuteState = 0;
        eCheck = 0;
        seatCheck = -1;
        slotCheck = 0;
        emptySince = 0;
    }

    /** A finger that is down when the situation changes: controls keep their keys until the lift but lose
     *  their lift action; aiming fingers switch to the new aim mode from where they are. */
    private void rezone(Track t) {
        if (t.kind == T_BUTTON) {
            t.stale = true;
            t.fireCut = false;                   // a trigger let go for a reload is not pulled in a new seat
            if (t.slideAims) {                   // it aimed when slid: it aims in the new situation from where it is
                t.drag = rightDrag();
                t.ax = t.x;
                t.ay = t.y;
            } else if (t.drag != D_ROSE) {
                t.drag = D_NONE;
            }
            // an added HORN or RAMP button belongs to the seat: its key must not stay down on foot (the drawer's
            // own cells keep theirs until the lift, as they always did)
            if (t.act == A_CELL && (t.key == CL_HORN || t.key == CL_RAMP_UP || t.key == CL_RAMP_DOWN))
                dropOwner(t.owner);
        } else if (t.kind == T_CELL) {
            t.stale = true;
        } else if (t.kind == T_ZONE) {
            boolean left = t.x0 < ZONE_X * w && t.y0 > BAR_Y * h && sit != SKYDIVE;
            if (left && stickMode() != SM_NONE && stick == null && stickZoneOk(t.x0, t.y0)) {
                t.kind = T_STICK;
                t.drag = D_NONE;                 // a gunner's second aim area must not keep aiming
                stick = t;
                stickAnchor(t);
                sector = -1;
            } else {
                t.drag = !left ? rightDrag() : (sit == GUNNER || sit == PASSENGER) ? rightDrag() : D_NONE;
                t.ax = t.x;
                t.ay = t.y;
            }
        }
    }

    /** The right zone's touch in this situation. */
    private int rightDrag() {
        switch (sit) {
            case FOOT: case SKYDIVE: case CANOPY: case LADDER: case PASSENGER:
                return D_LOOK;
            case DEAD:
                return kind() == 1 ? D_LOOK : D_NONE;   // the spectator camera looks; man down does nothing
            case JET: case HELI:
                return D_FLIGHT;
            case TANK: case CAR: case GUNNER: case BOAT:
                return settings.vehicleDrag ? D_LOOK : D_AIM;
            default:
                return D_NONE;
        }
    }

    /** The left stick's keys in this situation. */
    private int stickMode() {
        switch (sit) {
            case FOOT: return SM_MOVE;
            case CANOPY: return SM_GLIDE;
            case LADDER: return SM_CLIMB;
            case DEAD: return kind() == 1 ? SM_FREE : SM_NONE;
            case TANK: case CAR: case BOAT: return SM_DRIVE;
            case JET: return SM_JET;
            case HELI: return SM_HELI;
            default: return SM_NONE;
        }
    }

    private int lockKind() {
        switch (sit) {
            case FOOT: return LOCK_RUN;
            case TANK: case CAR: case BOAT: return pedalMode ? LOCK_NONE : LOCK_CRUISE;   // the pedals hold W
            case JET: return pedalMode ? LOCK_NONE : LOCK_THR;
            default: return LOCK_NONE;
        }
    }

    // the press engine
    // BF2 samples keys and mouse buttons once per input tick and drops a press whose down and up fall in
    // the same tick, so every press stays down at least minHold(). A key goes down again only after it has
    // been up for gapOf() (one press may wait for that). A held key goes up when its last owner lets go.

    private Key key(int code) {
        Key k = keys[code];
        if (k == null) {
            k = new Key(code);
            keys[code] = k;
            keyList.add(k);
        }
        return k;
    }

    private boolean isDown(int code) { return keys[code] != null && keys[code].sent; }

    /** The owner wants the key down, not before the time at (0: now). */
    private void hold(int code, long owner, long at) {
        Key k = key(code);
        if (at > k.notBefore) k.notBefore = at;
        if (k.sent && k.owners == 0 && owner < OWN_STICK) {
            // only the last tap's minimum hold keeps it down: a new finger press is a new press (a
            // semi-auto or bolt-action shot), not part of the old one
            k.fresh |= owner;
        } else {
            k.owners |= owner;
        }
        pump(k);
    }

    /** The owner lets go. A press that never got down (it waited for a gap or a delay) still happens once,
     *  so a quick tap is never lost. */
    private void release(int code, long owner) {
        Key k = keys[code];
        if (k == null) return;
        if ((k.fresh & owner) != 0) {
            k.fresh &= ~owner;
            k.queued = true;                             // its own press still comes, as a tap
            k.queuedHold = 0;
            pump(k);
            return;
        }
        if ((k.owners & owner) == 0) return;
        k.owners &= ~owner;
        if (k.owners == 0 && !k.sent && k.tapUntil == 0 && !k.queued) {
            k.queued = true;
            k.queuedHold = 0;
        }
        pump(k);
    }

    /** The owner lets go and any press it still waited for is dropped (cancels, latches, locks). */
    private void drop(int code, long owner) {
        Key k = keys[code];
        if (k == null || ((k.owners | k.fresh) & owner) == 0) return;
        k.owners &= ~owner;
        k.fresh &= ~owner;
        pump(k);
    }

    /** One press of at least the minimum hold (hold ms when that is longer). One press per key may wait
     *  for its turn; further ones are dropped. */
    private void tap(int code, long hold) {
        Key k = key(code);
        if (k.queued) return;
        k.queued = true;
        k.queuedHold = hold;
        pump(k);
    }

    /** A tap whose down waits until the time at. */
    private void tapAt(int code, long at) {
        Key k = key(code);
        if (at > k.notBefore) k.notBefore = at;
        tap(code, 0);
    }

    private void releaseOwner(long owner) {
        for (int i = 0; i < keyList.size(); i++) release(keyList.get(i).code, owner);
    }

    private void dropOwner(long owner) {
        for (int i = 0; i < keyList.size(); i++) drop(keyList.get(i).code, owner);
    }

    /** Sends what is due for one key; the service calls it again on later frames for what is not due yet. */
    private void pump(Key k) {
        if (k.tapUntil != 0 && now >= k.tapUntil) k.tapUntil = 0;
        if (k.fresh != 0 && !k.sent) {                   // the old press is up: the new one takes over
            k.owners |= k.fresh;
            k.fresh = 0;
        }
        boolean want = k.owners != 0 || k.tapUntil != 0 || (k.queued && !k.sent);
        if (want && !k.sent) {
            if (now < Math.max(k.upAt + gapOf(k), k.notBefore)) return;
            if (k.owners == 0 && k.tapUntil == 0) {      // the waiting press starts
                k.queued = false;
                k.tapUntil = now + Math.max(minHold(), k.queuedHold);
            }
            send(k, true);
        } else if (!want && k.sent) {
            if (now < k.downAt + minHold()) return;
            send(k, false);
        }
    }

    private void pumpAll() {
        for (int i = 0; i < keyList.size(); i++) pump(keyList.get(i));
    }

    private boolean keysBusy() {
        for (int i = 0; i < keyList.size(); i++) if (keyList.get(i).busy()) return true;
        return false;
    }

    private void send(Key k, boolean down) {
        k.sent = down;
        if (down) k.downAt = now; else k.upAt = now;
        if (k.code == LMB || k.code == RMB) {
            int b = k.code == LMB ? MotionEvent.BUTTON_PRIMARY : MotionEvent.BUTTON_SECONDARY;
            mouseMask = down ? mouseMask | b : mouseMask & ~b;
            GameActivity.mouse(mouseMask, down ? MotionEvent.ACTION_DOWN : MotionEvent.ACTION_UP, 0, 0, true);
        } else if (down) {
            GameActivity.keyDown(k.code);
        } else {
            GameActivity.keyUp(k.code);
        }
        // sprinting lowers the weapon and ends a zoom: the AIM wish follows
        if (down && k.code == SHIFT && sit == FOOT) {
            aimWish = zoomed;
            lastFirePress = 0;                           // the zoom sprint drops is not re-zoomed
        }
        invalidate();
    }

    /** Every finger, latch, lock and wish lets go. hard: the keys go up at once (the window lost focus),
     *  otherwise each after its minimum hold. */
    private void releaseAll(boolean hard) {
        tracks.clear();
        stick = null;
        dpadTrack = null;
        rlsTrack = null;
        dpadMask = 0;
        fanTrack = null;
        chipsTrack = null;
        for (Btn b : all) {
            b.fingers = 0;
            b.latchOwner = 0;
            b.latchKeys = null;
        }
        latchUsed = 0;
        hudBtn = 0;
        hudPressed = false;
        hudTrack = null;
        rclickArmed = false;
        drawerOpen = false;
        scoreLatched = false;
        crouchLatch = false;
        lock = LOCK_NONE;
        roseWaitKey = 0;
        roseStep = ROSE_IDLE;
        keyboardAt = 0;
        padWasd = 0;
        padLtDown = padRtDown = padSprint = false;
        padHeld.clear();
        stickMask = 0;
        sector = -1;
        sprintBlocked = false;
        restX = restY = 0;
        pedalClimb = 0;
        pedalWaits = 0;                                  // the presses it remembered are cleared below
        cancelSmart();
        for (int i = 0; i < keyList.size(); i++) {
            Key k = keyList.get(i);
            k.owners = 0;
            k.fresh = 0;                                 // a re-press would come back down with no finger to lift it
            k.queued = false;
            k.tapUntil = 0;
            if (hard && k.sent) send(k, false);
        }
        pumpAll();
        invalidate();
    }

    // what the weapon and the checks say
    private void weaponPoll() {
        int slot = slot();
        boolean z = bit(ww, 2), reloading = bit(ww, 4);
        int r = rounds();
        if (bit(ww, 6) && r != 255 && r > maxRounds[slot]) maxRounds[slot] = r;
        if (z != zoomed) {
            boolean was = zoomed;
            zoomed = z;
            if (aimWish == z) {
                if (aimPresses > 0) doubleTick();        // the zoom the player asked for arrived
                aimPresses = 0;
            } else if (aimWish == was) {
                // the game changed the zoom by itself. A bolt-action rifle drops the scope after a shot:
                // re-zoom once the weapon takes RMB again (same slot, within 1.5 s of a FIRE press)
                if (was && settings.rezoom && !reloading && slot == zoomSlot && lastFirePress != 0
                        && now - lastFirePress <= 1500) {
                    startAimWish(true);
                } else {
                    aimWish = z;
                }
            }
        }
        if (z) zoomSlot = slot;
        if (slot != lastPolledSlot) {
            lastPolledSlot = slot;
            aimWish = zoomed;                            // a weapon change ends a zoom wish
        }
        // the previous weapon for the WPN tap: the last different slot of the soldier's own weapon
        if (soldierWeapon() && bit(ww, 0) && slot != curSlot && slot != 0) {
            if (curSlot != 0) prevSlot = curSlot;
            curSlot = slot;
        }
        if (reloading && !wasReloading) {
            aimWish = zoomed;                            // a reload ends the zoom
            if (reloadReq) {
                doubleTick();
                reloadReq = false;
            }
            // a finger still on FIRE lets go so the gun can reload, and pulls again when it is done
            if (handGun()) {
                for (int i = 0; i < tracks.size(); i++) {
                    Track t = tracks.valueAt(i);
                    if ((t.act == A_FIRE || t.act == A_LFIRE) && t.kind == T_BUTTON && keys[LMB] != null
                            && (keys[LMB].owners & t.owner) != 0) {
                        drop(LMB, t.owner);
                        t.fireCut = true;
                    }
                }
            }
        } else if (!reloading && wasReloading) {
            for (int i = 0; i < tracks.size(); i++) {
                Track t = tracks.valueAt(i);
                if (t.fireCut) {
                    t.fireCut = false;
                    hold(LMB, t.owner, 0);
                }
            }
        }
        wasReloading = reloading;
        if (reloadReq) {
            if (!reloadWant() || slot != reloadSlot) {
                reloadReq = false;
            } else if (now >= reloadNext) {
                if (reloadPresses >= 6 || now - reloadSince >= 3000) {
                    reloadReq = false;
                    buzz();
                } else {
                    tap(KR, 0);
                    reloadPresses++;
                    reloadNext = now + 400;
                }
            }
        }
    }

    /** R would start a reload now. */
    private boolean reloadWant() { return (bit(ww, 6) ? bit(ww, 3) : rounds() == 0) && !bit(ww, 4); }

    /** RELOAD: R at once; while the weapon does not report reloading, R again (see weaponPoll). */
    private void reloadStart() {
        tap(KR, 0);
        if (reloadWant()) {
            reloadReq = true;
            reloadSince = now;
            reloadPresses = 1;
            reloadNext = now + 450;
            reloadSlot = slot();
        }
    }

    private boolean emptyMagazine() { return bit(ww, 6) && rounds() == 0 && bit(ww, 3) && !bit(ww, 4); }

    /** The auto-reload backstop: an empty magazine that stays empty for 400 ms reloads (BF2's own profile
     *  option 'Auto Reload' usually gets there first; the weapon ignores the second R). */
    private void backstopPoll() {
        if (!settings.autoReload || !handGun() || !emptyMagazine()) {
            emptySince = 0;
            backstopFired = false;
            return;
        }
        if (emptySince == 0) emptySince = now;
        else if (!backstopFired && !reloadReq && now - emptySince >= 400) {
            backstopFired = true;
            reloadStart();
        }
    }

    private void checksPoll() {
        int kind = kind();
        if (eCheck == E_ENTER) {
            if (kind == 3) {
                eCheck = 0;
                doubleTick();                            // boarded
            } else if (eTries == 1 && now - eAt >= 1100) {
                // BF2's use cooldown is 1 s: one more E if the vehicle is still in reach
                if ((kind == 2 || kind == 4) && bit(pw, 13)) {
                    tap(KE, 0);
                    eTries = 2;
                    eAt = now;
                } else {
                    eCheck = 0;
                    buzz();
                }
            } else if (eTries == 2 && now - eAt >= 1200) {
                eCheck = 0;
                buzz();
            }
        } else if (eCheck == E_EXIT) {
            if (kind != 3 || seat() != eSeat) {
                eCheck = 0;
            } else if (eTries == 1 && now - eAt >= 1100) {
                if (bit(pw, 13)) {
                    tap(KE, 0);
                    eTries = 2;
                    eAt = now;
                } else {
                    eCheck = 0;
                    buzz();
                }
            } else if (eTries == 2 && now - eAt >= 1200) {
                eCheck = 0;
                buzz();
            }
        }
        if (seatCheck >= 0) {
            if (kind == 3 && seat() == seatCheck) {
                seatCheck = -1;
                doubleTick();                            // seat changed
            } else if (now - seatAt >= 700) {
                if (seatTries == 1 && kind == 3 && free(seatCheck)) {
                    tap(KeyEvent.KEYCODE_F1 + seatCheck, 0);
                    seatTries = 2;
                    seatAt = now;
                } else {
                    seatCheck = -1;
                    buzz();
                }
            }
        }
        if (slotCheck != 0) {
            if (slot() == slotCheck) {
                slotCheck = 0;
            } else if (now - slotAt >= 500) {
                // only while the slot differs: pressing the active slot would switch its fire mode
                if (slotTries == 1 && slot() != slotCheck && bit(cw, slotCheck)) {
                    tap(KeyEvent.KEYCODE_0 + slotCheck, 0);
                    slotTries = 2;
                    slotAt = now;
                } else {
                    slotCheck = 0;
                    buzz();
                }
            }
        }
        chuteService();
    }

    /** CHUTE: armed for 3 s; key 9 as soon as the engine says the parachute can open (P.b6), checked
     *  against kind 4 (under the canopy) 400 ms after each release, at most 4 presses. */
    private void chuteService() {
        if (chuteState == 0) return;
        int kind = kind();
        if (kind == 4) {
            chuteState = 0;
            doubleTick();
            return;
        }
        boolean ready = kind == 2 && bit(pw, 6);
        if (chutePresses == 0) {
            if (ready) {
                tap(KeyEvent.KEYCODE_9, 0);
                chutePresses = 1;
                chuteCheckAt = now + minHold() + 400;
            } else if (now - chuteArmedAt >= 3000) {
                chuteState = 0;
                buzz();
            }
        } else if (now >= chuteCheckAt) {
            if (chutePresses >= 4 || now - chuteArmedAt >= 6000) {
                chuteState = 0;
                buzz();
            } else if (ready) {
                tap(KeyEvent.KEYCODE_9, 0);
                chutePresses++;
                chuteCheckAt = now + minHold() + 400;
            }
        }
    }

    private void chuteTap() {
        if (chuteState == 0) {
            chuteState = 1;
            chuteArmedAt = now;
            chutePresses = 0;
        }
        chuteService();
    }

    // smart AIM: the wish D against the truth Z (W.b2)
    private void startAimWish(boolean wish) {
        aimWish = wish;
        aimSince = now;
        aimClearMs = 0;
        aimPresses = 0;
        aimSlot = slot();
    }

    /** Presses RMB while the wish differs from the zoom, the weapon takes RMB (zoomable, not reloading) and
     *  the last RMB release is old enough that a press that worked has shown in W.b2. */
    private void aimReconcile() {
        if (aimWish == zoomed) return;
        if (!bit(ww, 1) || slot() != aimSlot) {
            aimWish = zoomed;                            // the weapon cannot zoom (any more)
            return;
        }
        if (bit(ww, 4)) return;                          // reloading refuses RMB
        Key k = key(RMB);
        if (k.sent || k.owners != 0 || k.queued || k.tapUntil != 0 || now - k.upAt < aimQuiet()) return;
        if (aimPresses >= 5) {
            aimWish = zoomed;
            buzz();
            return;
        }
        tap(RMB, 0);
        aimPresses++;
        lastSmartRmb = now;
    }

    /** The wish gives up after 2.5 s of time when the weapon was not reloading (a draw takes 0.5-1.6 s), and
     *  after 8 s in all. */
    private void aimPoll() {
        if (aimWish == zoomed) return;
        if (!bit(ww, 4)) aimClearMs += Math.max(0, now - lastPoll);
        if (aimClearMs >= 2500 || now - aimSince >= 8000) {
            aimWish = zoomed;
            buzz();
            return;
        }
        aimReconcile();
    }

    // overlays: commo rose, yes/no question, tips
    private boolean roseHeld() {
        if (roseWaitKey != 0) return true;
        for (int i = 0; i < tracks.size(); i++) if (tracks.valueAt(i).act == A_ROSE) return true;
        return false;
    }

    private void overlays() {
        boolean open = isRose(hudMode);
        boolean held = roseHeld();
        if (open && !held) {
            if (roseFreeSince == 0) roseFreeSince = now;
        } else {
            roseFreeSince = 0;
        }
        // a rose nobody holds hides the controls for at most 1 s
        boolean overlay = open && (held || now - roseFreeSince < 1000);
        if (overlay && !roseOverlay) {
            drawerOpen = false;
            fanTrack = null;
            chipsTrack = null;
        }
        if (!overlay && roseOverlay) wakeHeldBack = true;   // after the layout shows the controls again
        roseOpen = open;
        roseOverlay = overlay;
        if (open) {
            for (int i = 0; i < tracks.size(); i++) {
                Track t = tracks.valueAt(i);
                if (t.drag == D_ROSE && (t.bufX != 0 || t.bufY != 0)) {
                    look(t.bufX, t.bufY);
                    t.bufX = t.bufY = 0;
                }
            }
        }
        boolean q = bit(cw, 10);
        if (q) questionSeen = now;
        boolean shown = (q || (questionSeen != 0 && now - questionSeen < 400)) && !drawerOpen && !roseOverlay;
        if (shown && !questionShown) haptic();
        questionShown = shown;
    }

    private void tips() {
        if (!settings.hints || (tipText != null && now < tipUntil)) return;
        tipText = null;
        if (roseOverlay || drawerOpen) return;
        if (sit == FOOT && tip(TIP_MAP, "The MAP button opens the big map (drag it in EDIT HUD)")) return;
        if (visible(bSpot, A_ROSE)
                && tip(TIP_SPOT, "SPOT: tap to spot, hold and slide to pick from the commo rose")) return;
        // the levels' hiding, not act or off: tips() runs before layout(), which sets those, so they would be a
        // poll late (and off would still be the last context's on the first poll of a new one)
        if (sit == FOOT && !bLow.tierHide && tip(TIP_CROUCH, "CROUCH: hold it or swipe it down to go prone")) return;
        if (lockKind() != LOCK_NONE && stickAutoLock && settings.forwardLock
                && tip(TIP_LOCK, "Lift the stick in its top ring to lock RUN / CRUISE / THR; tap the tag to unlock")) return;
    }

    private boolean tip(int id, String message) {
        if ((settings.tips & id) != 0) return false;
        settings.tips |= id;
        settings.saveTips(getContext());
        tipText = message;
        tipUntil = now + 6000;
        return true;
    }

    /** b or one of its copies does act, and the player did not hide it. */
    private static boolean visible(Btn b, int act) {
        if (b.act == act && !b.off) return true;
        for (Btn c : b.copies) if (c.act == act && !c.off) return true;
        return false;
    }

    // what is shown
    private void show(Btn b, int act, int key, String label, float fr) {
        put(b, act, key, label, fr);
        for (Btn c : b.copies) if (c.on) put(c, act, key, label, fr);   // a copy does what its control does
    }

    private void put(Btn b, int act, int key, String label, float fr) {
        if (b.fingers > 0) return;
        BtnCfg cf = b.cfg;
        if (cf != null && cf.key1 != 0 && act != A_NONE) {
            // the player bound the control to a key: a plain tap control stays a tap, every other one holds it
            act = (act == A_TAP || act == A_ON_LIFT) && cf.trigger == TRIG_HOLD ? A_TAP : A_HOLD;
            key = cf.key1;
            label = bindName(cf.key1);
        }
        b.act = act;
        b.key = key;
        b.label = label;
        b.fr = fr;
        b.r = radius(b);
        b.seen = now;
    }

    /** Hidden, except a context control lingers 400 ms (the engine's entry and kit searches run 4 times
     *  a second) and a control under a finger stays until the lift. */
    private void hide(Btn b) {
        hideOne(b);
        for (Btn c : b.copies) hideOne(c);
    }

    private void hideOne(Btn b) {
        if (b.fingers > 0) return;
        if (b.linger && b.act != A_NONE && now - b.seen < 400) return;
        b.act = A_NONE;
    }

    /** Hidden at once (overlays, other modes), except under a finger. */
    private void gone(Btn b) {
        if (b.fingers == 0) b.act = A_NONE;
        for (Btn c : b.copies) if (c.fingers == 0) c.act = A_NONE;
    }

    /** The radius in pixels: the situation's size, the launcher's scale, then the levels' size (kept between
     *  0.025 h and 0.25 h). */
    private float radius(Btn b) {
        float r = b.fr * h * scale;
        float z = b.cfg != null ? b.size * b.cfg.scale : b.size;
        return z == 1f ? r : Math.max(0.025f * h, Math.min(0.25f * h, r * z));
    }

    private void layout() {
        logicalLayout();
        place();
        // a latched control that is gone from the screen lets its keys go
        for (Btn b : all) if (b.latchOwner != 0 && (b.act == A_NONE || b.off)) unlatch(b);
    }

    /** The levels' places, sizes and hiding over what the situation shows; never under a finger. The open MORE
     *  panel takes the play controls it covers (its touches never reach them: see down()). */
    private void place() {
        boolean drawer = mode == MODE_PLAY && drawerOpen;
        for (Btn b : all) {
            if (b.fingers > 0) continue;
            if (!b.on) b.act = A_NONE;                     // a copy or added button these levels do not have
            placeOne(b);
            if (drawer && b.group == G_PLAY && underDrawer(b.x, b.y)) b.act = A_NONE;
        }
    }

    private void placeOne(Btn b) {
        b.off = b.tierHide || (b.cfg != null && b.cfg.hidden);
        b.r = radius(b);
        b.x = b.px * w;                                    // fx * w when nothing is set: the default float
        b.y = b.py * h;
        if (customised(b)) {                               // what the player placed stays on the screen
            float r = Math.min(b.r, 0.5f * Math.min(w, h));
            b.x = Math.max(r, Math.min(w - r, b.x));
            b.y = Math.max(r, Math.min(h - r, b.y));
        }
    }

    /** Moved, resized, a copy or an added button. */
    private static boolean customised(Btn b) {
        return b.px != b.fx || b.py != b.fy || b.size != 1f || b.src != null || b.cell != 0;
    }

    /** Under the open MORE panel, or in the left zone its touches close it from. Proportional, so at the default
     *  places it takes exactly the left thumb's controls (WPN, the left FIRE, the lock tag; and YES, which the
     *  open panel never shows) on any screen. */
    private boolean underDrawer(float x, float y) {
        return (x >= 0.045f * w && x <= 0.435f * w && y >= 0.185f * h && y <= 0.925f * h)
                || (x < ZONE_X * w && y > BAR_Y * h);
    }

    /** What each control does and says in this mode and situation. */
    private void logicalLayout() {
        for (Btn b : menuButtons) gone(b);
        for (Btn b : hudButtons) gone(b);
        if (mode != MODE_PLAY) for (Btn b : playButtons) gone(b);
        if (mode == MODE_MENU) {
            // beside BF2's centred 4:3 menus, outside the 32 dp back-gesture strips
            show(mEsc, A_TAP, ESC, "ESC", 0.055f);
            show(mKeys, A_KEYS, 0, "KEYS", 0.055f);
        } else if (mode == MODE_HUD) {
            show(hEsc, A_TAP, ESC, "ESC", 0.055f);
            show(hYes, A_TAP, PG_UP, "YES", 0.055f);
            show(hNo, A_TAP, PG_DN, "NO", 0.055f);
            show(hKeys, A_KEYS, 0, "KEYS", 0.055f);
            show(hEnter, A_TAP, ENTER, "ENTER", 0.055f);
            show(hRclick, A_RCLICK, 0, "R-CLICK", 0.055f);
            // N cycles the squad and commander maps' zoom (in, further in, out); the mouse wheel does not reach them
            show(hZoomIn, A_TAP, KN, "ZOOM", 0.055f);
            gone(hZoomOut);
            show(hUp, A_TAP, KeyEvent.KEYCODE_DPAD_UP, "\u25B2", 0.045f);
            show(hLeftArrow, A_TAP, KeyEvent.KEYCODE_DPAD_LEFT, "\u25C0", 0.045f);
            show(hRightArrow, A_TAP, KeyEvent.KEYCODE_DPAD_RIGHT, "\u25B6", 0.045f);
            show(hDown, A_TAP, KeyEvent.KEYCODE_DPAD_DOWN, "\u25BC", 0.045f);
            if (hudMode == 15 || bit(cw, 11)) show(hCmdr, A_TAP, CAPS, "CMDR", 0.055f);
            if (settings.voice && (bit(cw, 11) || bit(cw, 12))) show(hTalk, A_HOLD, KV, "TALK", 0.055f);
            else if (settings.voice && bit(cw, 13)) show(hTalk, A_HOLD, KB, "TALK", 0.055f);
            else gone(hTalk);
        } else {
            playLayout();
            boolean inVehicle = sit == TANK || sit == CAR || sit == GUNNER || sit == PASSENGER || sit == JET
                    || sit == HELI || sit == BOAT;
            for (Btn k : userKeys) {
                // the F1-F5 seat keys show in a vehicle (always while EDIT HUD+ is open, so they can be set up)
                if (k.userVeh && !inVehicle && !propsMode) gone(k);
                else put(k, k.userAct, k.userKey, k.userLabel, k.userFr);
            }
        }
    }

    private void playLayout() {
        if (roseOverlay) {
            // the game steers the rose with the mouse: only the finger that holds it (and held keys) stay
            for (Btn b : playButtons) gone(b);
            return;
        }
        boolean alive = alive();
        show(bMore, A_MORE, 0, "MORE", 0.058f);
        if ((bit(cw, 12) || bit(cw, 11)) && alive && !bit(pw, 5)) show(bOrders, A_ROSE, KT, "ORDERS", 0.058f);
        else gone(bOrders);
        if (bit(cw, 11) && !bit(pw, 5)) show(bCmdr, A_TAP, CAPS, "CMDR", 0.058f);
        else gone(bCmdr);
        // voice chat, push to talk: B to the squad, V (squad leaders, commander) to the commander and leaders
        if (settings.voice && bit(cw, 13) && !bit(pw, 5)) show(bTalk, A_HOLD, KB, "TALK", 0.052f);
        else gone(bTalk);
        if (settings.voice && (bit(cw, 11) || bit(cw, 12)) && !bit(pw, 5)) show(bLeaders, A_HOLD, KV, "LEADERS", 0.052f);
        else gone(bLeaders);
        for (Btn b : cluster) hide(b);
        boolean air = air();
        switch (sit) {
            case FOOT:
                show(bFire, A_FIRE, LMB, "FIRE", 0.12f);
                rmbSlot(false);
                if (footReload()) show(bReload, A_RELOAD, KR, "RELOAD", 0.07f);
                show(bJump, A_JUMP, SPACE, "JUMP", 0.068f);
                show(bLow, A_CROUCH, CTRL, pose() == 2 ? "PRONE" : "CROUCH", 0.062f);
                if (bit(pw, 14)) show(bCam, A_ON_LIFT, KG, "PICKUP", 0.048f);
                if (alive) show(bSpot, A_ROSE, KQ, "SPOT", 0.06f);
                if (bit(pw, 13)) show(bEnter, A_ENTER, KE, "ENTER", 0.07f);
                if (itemsCarried() >= 2) show(bUpper, A_WPN, 0, "WPN", 0.065f);
                break;
            case SKYDIVE:
                // the engine stows the weapon and ignores everything but key 9 and the view
                show(bFire, A_CHUTE, KeyEvent.KEYCODE_9, "CHUTE", 0.13f);
                show(bLeft, A_CHUTE, KeyEvent.KEYCODE_9, "CHUTE", 0.13f);
                break;
            case CANOPY:
                show(bFire, A_FIRE, LMB, "FIRE", 0.12f);
                rmbSlot(true);
                reloadSlotOrPlain();
                if (bit(pw, 13)) show(bEnter, A_ENTER, KE, "ENTER", 0.07f);
                if (itemsCarried() >= 2) show(bUpper, A_WPN, 0, "WPN", 0.065f);
                if (alive) show(bSpot, A_ROSE, KQ, "SPOT", 0.06f);
                break;
            case LADDER:
                show(bJump, A_LETGO, 0, "LET GO", 0.068f);
                if (bit(pw, 15) && bit(ww, 0)) {
                    show(bFire, A_FIRE, LMB, "FIRE", 0.12f);
                    rmbSlot(false);
                    if (footReload()) show(bReload, A_RELOAD, KR, "RELOAD", 0.07f);
                }
                if (alive) show(bSpot, A_ROSE, KQ, "SPOT", 0.06f);
                break;
            case DEAD:
                show(bFire, A_TAP, ENTER, "SPAWN", 0.10f);
                break;
            case TANK: {
                int vtype = (cw >>> 16) & 15;
                if (bit(pw, 9)) show(bFire, A_FIRE, LMB, "FIRE", 0.12f);
                if (bit(pw, 10)) show(bRmb, A_RMB, RMB, vtype == 0 ? "MG" : vtype == 1 ? "TOW" : vtype == 5 ? "MISSILE" : "ALT", 0.075f);
                else if (bit(ww, 1)) show(bRmb, A_AIM, RMB, "AIM", 0.075f);
                if (bit(pw, 11)) show(bReload, A_TAP, KX, "SMOKE", 0.07f);
                if (bit(pw, 12)) show(bJump, A_TAP, KF, "WPN", 0.068f);
                seatControls(false);
                break;
            }
            case CAR:
                seatControls(false);
                break;
            case GUNNER:
                // an aircraft's second seat (a jet's weapons officer, a helicopter gunner) always gets FIRE
                if (bit(pw, 9) || air) show(bFire, A_FIRE, LMB, "FIRE", 0.12f);
                if (bit(pw, 10)) show(bRmb, A_RMB, RMB, air ? "GUIDED" : "ALT", 0.075f);
                else if (bit(ww, 1)) show(bRmb, A_AIM, RMB, "AIM", 0.075f);
                // a jet's weapons officer turns the laser camera on with the right button, which is neither an
                // alt-fire weapon nor a zoom: aircraft gunner seats always have it
                else if (air) show(bRmb, A_RMB, RMB, "CAMERA", 0.075f);
                if (bit(pw, 11) && controlMap != 4) show(bReload, A_TAP, KX, air ? "FLARES" : "SMOKE", 0.07f);
                if (bit(pw, 12)) show(bJump, A_TAP, KF, "WPN", 0.068f);
                if (!air && controlMap == 1) show(bLow, A_DUCK, CTRL, "DUCK", 0.062f);
                if (settings.leftFire && bit(pw, 9)) show(bLeft, A_LFIRE, LMB, "FIRE", 0.10f);
                if (settings.leftFire && bit(pw, 10)) show(bUpper, A_LALT, RMB, air ? "GUIDED" : "ALT", 0.065f);
                seatControls(true);
                break;
            case PASSENGER:
                show(bFire, A_FIRE, LMB, "FIRE", 0.12f);
                rmbSlot(true);
                reloadSlotOrPlain();
                if (itemsCarried() >= 2) show(bUpper, A_WPN, 0, "WPN", 0.065f);
                if (settings.leftFire) show(bLeft, A_LFIRE, LMB, "FIRE", 0.10f);
                if (bit(pw, 13)) show(bCorner, A_EXIT, KE, air ? "EJECT" : "EXIT", 0.05f);
                if (nextFreeSeat() >= 0) show(bSeat, A_SEAT, 0, SEAT_LABELS[nextFreeSeat()], 0.045f);
                if (alive) show(bSpot, A_ROSE, KQ, "SPOT", 0.06f);
                break;
            case JET: case HELI:
                if (bit(pw, 9)) show(bFire, A_FIRE, LMB, "FIRE", 0.12f);
                if (bit(pw, 10)) show(bRmb, A_RMB, RMB, sit == JET ? "MSL/BMB" : "ALT", 0.075f);
                if (bit(pw, 12)) show(bJump, A_TAP, KF, "WPN", 0.068f);
                show(bLow, A_LOOK, CTRL, "LOOK", 0.062f);
                if (bit(pw, 11)) show(bUpper, A_TAP, KX, "FLARES", 0.065f);
                seatControls(true);
                break;
            case BOAT:
                if (bit(pw, 9)) show(bFire, A_FIRE, LMB, "FIRE", 0.12f);
                if (bit(pw, 10)) show(bRmb, A_RMB, RMB, "ALT", 0.075f);
                else if (bit(ww, 1)) show(bRmb, A_AIM, RMB, "AIM", 0.075f);
                if (bit(pw, 12)) show(bJump, A_TAP, KF, "WPN", 0.068f);
                seatControls(false);
                break;
        }
        if (lock != LOCK_NONE) show(bTag, A_TAG, 0, LOCK_LABELS[lock], 0.045f);
        // the open MORE panel takes the controls it covers in place()
        pedalControls();
        extraControls();
        if (questionShown) {
            show(bYes, A_ON_LIFT, PG_UP, "YES", 0.055f);
            show(bNo, A_ON_LIFT, PG_DN, "NO", 0.055f);
        } else {
            gone(bYes);
            gone(bNo);
        }
    }

    /** GAS and BRAKE, or THR+ / UP, THR- / DOWN and AB, in pedal mode (the cluster loop hid them). */
    private void pedalControls() {
        if (!pedalMode) return;
        if (sit == JET || sit == HELI) {
            show(bThrUp, A_PEDAL, KW, sit == JET ? "THR+" : "UP", 0.07f);
            show(bThrDown, A_PEDAL, KS, sit == JET ? "THR-" : "DOWN", 0.065f);
            if (sit == JET) show(bBoost, A_PEDAL, SHIFT, "AB", 0.06f);
        } else {
            show(bGas, A_PEDAL, KW, "GAS", 0.07f);
            show(bBrake, A_PEDAL, KS, "BRAKE", 0.065f);
        }
    }

    /** MORE actions the player added as buttons: shown where MORE offers them now (lingering like context
     *  controls). */
    private void extraControls() {
        for (Btn e : extras) {
            if (e.on && cellShown(e.cell)) show(e, A_CELL, e.cell, cellLabel(e.cell), 0.055f);
            else hide(e);
        }
    }

    /** EXIT/EJECT, SEAT, CAM and SPOT of a vehicle seat (camera: the seat has a camera of its own). */
    private void seatControls(boolean ejectInAir) {
        boolean air = ejectInAir && air();
        if (bit(pw, 13)) show(bCorner, A_EXIT, KE, air ? "EJECT" : "EXIT", 0.05f);
        int next = nextFreeSeat();
        if (next >= 0) show(bSeat, A_SEAT, 0, SEAT_LABELS[next], 0.045f);
        show(bCam, A_TAP, KC, "CAM", 0.048f);
        if (alive()) show(bSpot, A_ROSE, KQ, "SPOT", 0.06f);
    }

    /** The right mouse button's spot with the soldier's weapon: smart AIM when RMB zooms, a plain hold
     *  when it does something else (grenade power, the C4 detonator). orNothing: no weapon published
     *  (canopy, passenger seats) still gives a plain RMB labelled AIM. */
    private void rmbSlot(boolean orNothing) {
        if (orNothing && ww == 0) show(bRmb, A_RMB, RMB, "AIM", 0.075f);
        else if (bit(ww, 5)) show(bRmb, A_RMB, RMB, slot() == 4 ? "THROW" : "ALT", 0.075f);
        else if (bit(ww, 1)) show(bRmb, A_AIM, RMB, "AIM", 0.075f);
    }

    /** RELOAD when a reload is possible: magazine guns with R useful or reloading, and the single-shot
     *  launchers (the engine never marks those R useful) when empty or reloading. */
    private boolean footReload() {
        return (bit(ww, 6) && (bit(ww, 3) || bit(ww, 4)))
                || (!bit(ww, 6) && !bit(ww, 5) && bit(ww, 1) && (bit(ww, 4) || rounds() == 0));
    }

    private void reloadSlotOrPlain() {
        if (ww == 0) show(bReload, A_TAP, KR, "RELOAD", 0.07f);
        else if (footReload()) show(bReload, A_RELOAD, KR, "RELOAD", 0.07f);
    }

    // touch
    private boolean menuGesture;

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (w <= 0 || h <= 0) return false;
        if (editor != null) return editor.touch(e);      // every touch, even a mouse's or with the controls hidden
        if (propsMode) return propsTouch(e);             // EDIT HUD+: a tap selects a control, no key is sent
        // a mouse is the game's own mouse (SDL), and it hides the controls in the automatic setting
        if (e.getToolType(0) == MotionEvent.TOOL_TYPE_MOUSE || e.isFromSource(InputDevice.SOURCE_MOUSE)) {
            peripheralUsed();
            return false;
        }
        if (settings.touchMode == TouchSettings.TOUCH_HIDDEN) return false;   // SDL turns touches into clicks
        if (peripheralAt != 0 && e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            peripheralAt = 0;                        // a finger brings the hidden controls back
            invalidate();
        }
        now = SystemClock.uptimeMillis();
        final int action = e.getActionMasked();
        if (mode == MODE_MENU) return menuTouch(e, action);
        switch (action) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_POINTER_DOWN: {
                // a new gesture while fingers of an older one are still known: their lift never arrived
                if (action == MotionEvent.ACTION_DOWN) {
                    if (tracks.size() > 0) forgetFingers();
                    // deliver the touch samples as they come, not batched to the frame: the shortest path to the game
                    if (Build.VERSION.SDK_INT >= 21) requestUnbufferedDispatch(e);
                } else {
                    syncPointers(e);                     // a finger whose lift never came must not keep a control
                }
                int i = e.getActionIndex();
                down(e.getPointerId(i), e.getX(i), e.getY(i));
                break;
            }
            case MotionEvent.ACTION_MOVE:
                syncPointers(e);
                for (int i = 0; i < e.getPointerCount(); i++) move(e.getPointerId(i), e.getX(i), e.getY(i));
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_POINTER_UP: {
                // each lift is its own: only the finger at getActionIndex() ends, every other finger keeps what it holds
                int i = e.getActionIndex();
                int id = e.getPointerId(i);
                Track t = tracks.get(id);
                if ((e.getFlags() & FLAG_POINTER_CANCELED) != 0) {
                    if (t != null) forget(t);            // a palm the system cancelled: nothing acts
                } else {
                    move(id, e.getX(i), e.getY(i));
                    t = tracks.get(id);
                    if (t != null) up(t);
                }
                // the last finger is up: whatever is still known has lost its lift
                if (action == MotionEvent.ACTION_UP && tracks.size() > 0) forgetFingers();
                break;
            }
            case MotionEvent.ACTION_CANCEL:
                // the system took the whole gesture: every finger lets go, a TOGGLE latch stays as it is
                forgetFingers();
                cancelSmart();
                break;
            default:
                break;
        }
        layout();
        service();
        invalidate();
        return true;
    }

    /** MotionEvent.FLAG_CANCELED (API 33) on an ACTION_POINTER_UP / ACTION_UP: that finger was cancelled, not lifted. */
    private static final int FLAG_POINTER_CANCELED = 0x20;

    /** Fingers the pad still knows but the event no longer lists lost their lift: they let go without acting. */
    private void syncPointers(MotionEvent e) {
        for (int i = tracks.size() - 1; i >= 0; i--) {
            if (i >= tracks.size()) continue;
            Track t = tracks.valueAt(i);
            if (e.findPointerIndex(t.id) < 0) forget(t);
        }
    }

    /** Menus: ESC and KEYS; any other touch is not consumed, so SDL turns it into a left click. */
    private boolean menuTouch(MotionEvent e, int action) {
        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN) {
            int i = e.getActionIndex();
            Btn b = hit(e.getX(i), e.getY(i));
            if (action == MotionEvent.ACTION_DOWN) menuGesture = b != null;
            if (b == null || !menuGesture) return menuGesture;
            haptic();
            if (b.act == A_KEYS) keyboard();
            else tap(b.key, 0);
            service();
            invalidate();
            return true;
        }
        return menuGesture;
    }

    /** The control under a point: among those whose 1.3 r circle holds it, the nearest relative to r. */
    private Btn hit(float x, float y) {
        Btn best = null;
        float bestScore = 1.3f;
        for (Btn b : all) {
            if (b.act == A_NONE || b.off || b.r <= 0) continue;
            float score = btnScore(b, x, y);
            if (score <= bestScore) {
                best = b;
                bestScore = score;
            }
        }
        return best;
    }

    private void down(int id, float x, float y) {
        if (id < 0 || id > 31) return;
        Track old = tracks.get(id);
        if (old != null) forget(old);                    // the id came back: its old lift was lost
        Track t = new Track();
        t.id = id;
        t.owner = 1L << id;
        t.x0 = t.x = t.lx = t.ax = x;
        t.y0 = t.y = t.ly = t.ay = y;
        t.t0 = now;
        tracks.put(id, t);
        if (mode == MODE_HUD) {
            Btn b = hit(x, y);
            if (b != null) buttonDown(t, b);
            else if (hudTrack == null && hudBtn == 0) hudPointDown(t);   // one pointer at a time
            return;
        }
        if (scoreLatched) {
            scoreUp();                                   // the touch that ends SCORE is eaten
            return;
        }
        if (drawerOpen) {
            int cell = cellAt(x, y);
            if (cell != 0) {
                cellDown(t, cell);
                return;
            }
            if (x >= 0.045f * w && x <= 0.435f * w && y >= 0.185f * h && y <= 0.925f * h) return;
            if (x < ZONE_X * w && y > BAR_Y * h) {
                setDrawer(false);                        // a left-zone touch outside the panel closes it
                return;
            }
        } else {
            if (fanTrack != null) {
                int s = petalAt(x, y);
                if (s > 0) {
                    haptic();
                    pickSlot(s);
                    fanTrack = null;
                    return;
                }
            }
            if (chipsTrack != null) {
                int i = chipAt(x, y);
                if (i >= 0) {
                    haptic();
                    pickSeat(i);
                    chipsTrack = null;
                    return;
                }
            }
        }
        Btn b = hit(x, y);
        if (b != null) buttonDown(t, b);
        else zoneDown(t);
    }

    private void move(int id, float x, float y) {
        Track t = tracks.get(id);
        if (t == null) return;
        t.x = x;
        t.y = y;
        float dx = x - t.x0, dy = y - t.y0;
        float d = (float) Math.sqrt(dx * dx + dy * dy);
        if (d > t.travel) t.travel = d;
        switch (t.kind) {
            case T_STICK:
                stickMove(t);
                if (t.dpad) dpadUpdate(t);
                break;
            case T_DPAD:
                dpadUpdate(t);
                break;
            case T_POINT:
                hudPointMove(t);
                break;
            case T_BUTTON:
                if (!t.stale && !t.passed && (t.act == A_ENTER || t.act == A_ON_LIFT) && t.travel >= TAP_MOVE * h
                        && !isStatic(t.btn)) {
                    passThrough(t);
                    break;
                }
                if (t.act == A_CROUCH && !t.stale && !t.done && y - t.y0 >= 0.06f * h) prone(t);
                drag(t);
                break;
            case T_ZONE:
            case T_CELL:
                drag(t);
                break;
            default:
                break;
        }
        t.lx = x;
        t.ly = y;
    }

    private void up(Track t) {
        tracks.remove(t.id);
        switch (t.kind) {
            case T_STICK:
                stickUp(t);
                break;
            case T_BUTTON:
                buttonUp(t);
                break;
            case T_POINT:
                hudPointUp(t);
                break;
            default:
                break;
        }
        dpadEnd(t);                                      // every D-pad key goes up with its finger
        if (t == rlsTrack) rlsTrack = null;
        if (t.act == A_ROSE && !t.stale) roseLift(t);
        if (t.drag == D_FLIGHT) {
            // a FIRE / RMB press within 250 ms carries this deflection on, so the aircraft keeps turning
            carryAt = now;
            carryDx = t.x - t.ax;
            carryDy = t.y - t.ay;
            carryDrag = t.drag;
        }
        if (t.btn != null && t.btn.fingers > 0) t.btn.fingers--;
        if (fanTrack == t) fanTrack = null;
        if (chipsTrack == t) chipsTrack = null;
        releaseOwner(t.owner);
        if (t.act == A_PEDAL) pedals(true);              // counted again without this finger
    }

    /** A new gesture started while fingers of the old one were still known: they are gone without acting. */
    private void forgetFingers() {
        while (tracks.size() > 0) forget(tracks.valueAt(0));
    }

    /** A finger whose lift was lost: what it held goes up, its controls are free again, nothing acts. */
    private void forget(Track t) {
        tracks.remove(t.id);
        if (t.btn != null && t.btn.fingers > 0) t.btn.fingers--;
        if (t.kind == T_BUTTON && t.act == A_AIM && !t.stale && settings.aimMode == TouchSettings.AIM_HOLD) aimUp(t);
        if (t.kind == T_POINT && t == hudTrack) hudTrack = null;     // a cancelled touch clicks nothing
        if (t == stick) {
            stick = null;
            setStickKeys(0, false);
        }
        dpadEnd(t);
        if (t == rlsTrack) rlsTrack = null;
        if (fanTrack == t) fanTrack = null;
        if (chipsTrack == t) chipsTrack = null;
        dropOwner(t.owner);
        if (t.act == A_PEDAL) pedals(false);
    }

    /** A touch that is not on a control: the left stick, a look / aim / flight touch, or nothing. */
    private void zoneDown(Track t) {
        float x = t.x0, y = t.y0;
        boolean left = x < ZONE_X * w;
        if (roseOverlay) {
            // any mouse movement would move the rose pointer: only the left stick works; other touches
            // wait and act when the rose goes (wakeTouches)
            if (left && y > BAR_Y * h && leftPadDown(t, x, y)) return;
            t.heldBack = true;
            return;
        }
        if (rlsOn && rlsHit(x, y)) {                     // the right look stick takes its own touch, anywhere else
            rlsDown(t);
            return;
        }
        if (sit == SKYDIVE) {
            zone(t, D_LOOK);                             // the whole screen looks; the dive follows the view
            return;
        }
        if (left) {
            if (y <= BAR_Y * h) return;                  // the top bar's strip and BF2's chat lines
            if (leftPadDown(t, x, y)) return;
            if (sit == GUNNER || sit == PASSENGER) zone(t, rightDrag());   // a second aim area
            else zone(t, D_NONE);                        // becomes the stick when the situation has one
            return;
        }
        zone(t, rightDrag());
    }

    private void zone(Track t, int drag) {
        t.kind = T_ZONE;
        t.drag = drag;
        t.ax = t.x;
        t.ay = t.y;
        t.lx = t.x;
        t.ly = t.y;
    }

    /** ENTER, PICKUP, YES and NO moved 0.025 H: the touch becomes the zone's own touch from its down point
     *  and never sends the key. */
    private void passThrough(Track t) {
        t.passed = true;
        float x = t.x, y = t.y;
        t.kind = T_IGNORE;
        t.act = A_NONE;
        t.x = t.x0;
        t.y = t.y0;
        zoneDown(t);
        t.x = x;
        t.y = y;
        if (t.kind == T_STICK) stickMove(t);
        else if (t.kind == T_ZONE) drag(t);
    }

    // controls
    private void buttonDown(Track t, Btn b) {
        t.kind = T_BUTTON;
        t.btn = b;
        t.act = b.act;
        t.key = b.key;
        b.fingers++;
        haptic();
        final BtnCfg cfg = b.cfg;
        final boolean toggling = toggleOn(b);
        if (toggling && b.latchOwner != 0) {
            // TOGGLE: the second press lets the keys go; this finger does nothing else
            unlatch(b);
            t.act = A_NONE;
            t.slideAims = false;
            return;
        }
        switch (b.act) {
            case A_TAP: if (!toggling) tap(b.key, 0); break;
            case A_KEYS: keyboard(); break;
            case A_FIRE: fireDown(t); break;
            case A_LFIRE: hold(LMB, t.owner, 0); break;
            case A_CHUTE: chuteTap(); break;
            case A_AIM: aimDown(t); break;
            case A_RMB: case A_LALT: hold(RMB, t.owner, sit == FOOT ? stopSprint() : 0); break;
            case A_JUMP: jumpDown(t); break;
            case A_LETGO:
                // a ladder or grappling rope lets go on Space, a zipline only on E
                tap(((cw >>> 20) & 3) == 1 ? KE : SPACE, 150);
                break;
            case A_RELOAD: reloadStart(); break;
            case A_CROUCH: crouchDown(t); break;
            case A_DUCK:
                if (settings.crouchToggle) setCrouchLatch(!crouchLatch);
                else hold(CTRL, t.owner, 0);
                break;
            case A_HOLD:
                hold(t.key, t.owner, 0);                 // up when the finger lifts (releaseOwner)
                break;
            case A_LOOK:
                // free look: LeftCtrl while held; the finger turns the camera like the aim stick
                hold(CTRL, t.owner, 0);
                t.drag = D_CAM;
                break;
            case A_EXIT:
                t.holdUntil = now + exitHold();
                if (now >= t.holdUntil) exitNow(t);
                break;
            case A_SEAT: t.holdUntil = now + 300; break;
            case A_WPN: t.holdUntil = now + 250; break;
            case A_ROSE:
                hold(b.key, t.owner, 0);
                t.drag = D_ROSE;
                break;
            case A_TAG: unlock(); break;
            case A_MORE: setDrawer(!drawerOpen); break;
            case A_RCLICK:
                rclickArmed = !rclickArmed;
                GameActivity.log("[touch] R-CLICK " + (rclickArmed ? "waits for a tap" : "off") + " on HUD mode " + hudMode);
                break;
            case A_WHEEL: GameActivity.mouse(0, MotionEvent.ACTION_SCROLL, 0, b.key, false); break;
            case A_PEDAL: pedals(true); break;
            case A_CELL: if (cellAct(t, b.key) && drawerOpen) setDrawer(false); break;
            default: break;                              // A_ENTER and A_ON_LIFT act at the lift
        }
        // COMBO: the second key goes down with the first, held by the same finger (or the same latch)
        if (cfg != null && cfg.key2 != 0 && b.act != A_NONE) {
            long at = (cfg.key2 == LMB || cfg.key2 == RMB) && sit == FOOT ? stopSprint() : 0;
            hold(cfg.key2, t.owner, at);
        }
        if (toggling) latch(b);
        boolean aims = defaultAims(b);
        // DRAG / SWIPE PASS-THROUGH per control: static ignores the slide, swipe turns the camera with it
        if (cfg != null && cfg.swipeMode == SW_STATIC) aims = false;
        else if (cfg != null && cfg.swipeMode == SW_SWIPE) aims = true;
        t.slideAims = aims;
        if (aims) {
            // pressing and sliding aims with the same thumb
            t.drag = rightDrag();
            if (t.drag == D_FLIGHT && t.drag == carryDrag && now - carryAt <= 250) {
                t.ax = t.x - carryDx;
                t.ay = t.y - carryDy;
                carryAt = 0;
            }
        }
    }

    /** The controls whose slide aims by default: FIRE, AIM, RMB, ALT and the pedals, except the left thumb's own. */
    private boolean defaultAims(Btn b) {
        boolean aims = b.act == A_FIRE || b.act == A_AIM || b.act == A_RMB || b.act == A_LALT
                || (b.act == A_PEDAL && sit != HELI);   // in tilt mode only one flight finger counts (sticks())
        // the left thumb moves in the left zone: a control there does not turn the view (like the left FIRE)
        if (aims && b.x < ZONE_X * w && b.y > BAR_Y * h && stickMode() != SM_NONE) aims = false;
        return aims;
    }

    private static boolean isStatic(Btn b) { return b != null && b.cfg != null && b.cfg.swipeMode == SW_STATIC; }

    private void buttonUp(Track t) {
        if (t.stale) return;
        switch (t.act) {
            case A_AIM: aimUp(t); break;
            case A_ENTER: enterTap(); break;
            case A_ON_LIFT: tap(t.key, 0); break;
            case A_SEAT:
                if (!t.done) {
                    int i = nextFreeSeat();              // a tap: the next free seat after ours
                    if (i >= 0) selectSeat(i);
                } else if (chipsTrack == t) {
                    int i = chipAt(t.x, t.y);
                    if (i >= 0) pickSeat(i);
                }
                break;
            case A_WPN:
                if (!t.done) wpnTap();
                else if (fanTrack == t) {
                    int s = petalAt(t.x, t.y);           // lifting off the petals cancels
                    if (s > 0) pickSlot(s);
                }
                break;
            default:
                break;
        }
    }

    /** Timed holds of the fingers on controls: EXIT's confirm ring, the seat chips, the slot fan, prone. */
    private void holdTimers() {
        for (int i = 0; i < tracks.size(); i++) {
            Track t = tracks.valueAt(i);
            if (t.kind != T_BUTTON || t.stale || t.done || t.holdUntil == 0 || now < t.holdUntil) continue;
            invalidate();
            switch (t.act) {
                case A_EXIT: exitNow(t); break;
                case A_SEAT:
                    if (!drawerOpen) {
                        t.done = true;
                        chipsTrack = t;
                        haptic();
                    }
                    break;
                case A_WPN:
                    if (!drawerOpen) {
                        t.done = true;
                        fanTrack = t;
                        haptic();
                    }
                    break;
                case A_CROUCH:
                    if (settings.crouchToggle) prone(t);
                    break;
                default:
                    break;
            }
        }
    }

    private void fireDown(Track t) {
        long at = sit == FOOT ? stopSprint() : 0;
        // a smart-AIM press younger than 220 ms: the shot waits so it is not lost in the zoom delay
        if (lastSmartRmb != 0 && now - lastSmartRmb < 220) at = Math.max(at, lastSmartRmb + 220);
        hold(LMB, t.owner, at);
        lastFirePress = now;
        if (settings.autoReload && handGun() && emptyMagazine() && !reloadReq) {
            backstopFired = true;
            reloadStart();
        }
    }

    /** On foot, FIRE / AIM / ALT end a sprint: the RUN lock and Shift go up first, and the button may go
     *  down 60 ms after Shift is really up (BF2 lowers the weapon while sprinting). Returns that time, or 0
     *  when Shift was not down. */
    private long stopSprint() {
        Key k = keys[SHIFT];
        boolean down = k != null && k.sent;
        long upAt = down ? Math.max(now, k.downAt + minHold()) : 0;   // when Shift can go up
        unlockRun();
        if (stick != null && stickDeflection(stick) >= sprintResetMag()) sprintBlocked = true;
        stickMap();
        return down ? upAt + 60 : 0;
    }

    private void aimDown(Track t) {
        long at = sit == FOOT ? stopSprint() : 0;
        if (at > 0) {
            Key k = key(RMB);
            if (at > k.notBefore) k.notBefore = at;
        }
        t.zoomedAtDown = zoomed;
        // TOGGLE and PEEK: each touch asks for the other zoom state; while a press is still unconfirmed
        // (D != Z) that is the wish already, so hammering never flips it back
        boolean wish = settings.aimMode == TouchSettings.AIM_HOLD || !zoomed;
        if (wish != aimWish || aimWish == zoomed) startAimWish(wish);
        aimReconcile();
    }

    private void aimUp(Track t) {
        if (settings.aimMode == TouchSettings.AIM_HOLD
                || (settings.aimMode == TouchSettings.AIM_PEEK && !t.zoomedAtDown && now - t.t0 >= 400)) {
            if (aimWish) startAimWish(false);
            aimReconcile();
        }
    }

    private void jumpDown(Track t) {
        long at = 0;
        if (crouchLatch) {
            at = ctrlUpTime() + 60;                      // LeftCtrl up first, Space 60 ms after it
            setCrouchLatch(false);
        }
        hold(SPACE, t.owner, at);
    }

    /** When LeftCtrl will be up if it is let go now. */
    private long ctrlUpTime() {
        Key c = keys[CTRL];
        return c != null && c.sent ? Math.max(now, c.downAt + minHold()) : now;
    }

    private void crouchDown(Track t) {
        unlockRun();
        if (pose() == 2) {
            tap(KZ, 0);                                  // prone: a tap gets up
            t.done = true;
            return;
        }
        if (settings.crouchToggle) {
            setCrouchLatch(!crouchLatch);
            t.holdUntil = now + 400;                     // a 400 ms hold toggles prone
        } else {
            hold(CTRL, t.owner, 0);                      // LeftCtrl follows the finger
        }
    }

    /** Prone (a hold or a swipe down on CROUCH): LeftCtrl up, then Z 60 ms later. */
    private void prone(Track t) {
        t.done = true;
        boolean ctrl = isDown(CTRL);
        long at = ctrlUpTime() + 60;
        setCrouchLatch(false);
        drop(CTRL, t.owner);
        tapAt(KZ, ctrl ? at : 0);
        haptic();
    }

    private void setCrouchLatch(boolean on) {
        if (on == crouchLatch) return;
        crouchLatch = on;
        if (on) hold(CTRL, OWN_CROUCH, 0);
        else drop(CTRL, OWN_CROUCH);
    }

    /** EXIT and the seat buttons hold 300 ms before E (setting); ejecting and every aircraft seat 100 ms
     *  more, because leaving an aircraft means a parachute jump. */
    private long exitHold() { return settings.exitHold + (air() ? 100 : 0); }

    private void exitNow(Track t) {
        t.done = true;
        haptic();
        tap(KE, 0);
        eCheck = E_EXIT;
        eTries = 1;
        eAt = now;
        eSeat = seat();
    }

    private void enterTap() {
        tap(KE, 0);
        eCheck = E_ENTER;
        eTries = 1;
        eAt = now;
    }

    private void selectSeat(int i) {
        tap(KeyEvent.KEYCODE_F1 + i, 0);
        seatCheck = i;
        seatTries = 1;
        seatAt = now;
    }

    /** A seat chosen on a chip or in MORE: only a free one (taken seats and our own do nothing). */
    private void pickSeat(int i) {
        if (free(i)) selectSeat(i);
    }

    /** WPN tap: the previous weapon if it is still carried, otherwise F (next weapon). Ignored while a
     *  switch is unconfirmed. */
    private void wpnTap() {
        if (slotCheck != 0) return;
        int p = prevSlot;
        if (!settings.wpnNext && p >= 1 && p <= 8 && bit(cw, p) && p != slot()) selectSlot(p);
        else tap(KF, 0);
    }

    private void selectSlot(int s) {
        tap(KeyEvent.KEYCODE_0 + s, 0);
        slotCheck = s;
        slotTries = 1;
        slotAt = now;
    }

    /** A fan petal or a MORE digit: the active slot's key again switches its fire mode (unchecked). */
    private void pickSlot(int s) {
        if (s == slot()) tap(KeyEvent.KEYCODE_0 + s, 0);
        else selectSlot(s);
    }

    /** Lifting SPOT / ORDERS / SQ ROSE sends the rose item under the pointer. BF2 sends an item only on a
     *  left click while the rose is open (its buttons act on GIOk, which is LMB); letting go of Q / T just
     *  closes the rose. So Q / T stays down (OWN_ROSE) until the rose shows (at most 400 ms), the steering
     *  still held back goes in, LMB clicks once BF2 has moved its pointer, and Q / T goes up after the
     *  click (roseService). A still tap picks the centre item: spot what the crosshair is on. */
    private void roseLift(Track t) {
        if (roseWaitKey != 0 && roseWaitKey != t.key) roseEnd();
        hold(t.key, OWN_ROSE, 0);
        roseWaitKey = t.key;
        roseStep = ROSE_WAIT;
        roseAt = now + 400;
        roseBufX = t.bufX;
        roseBufY = t.bufY;
        t.bufX = t.bufY = 0;
    }

    private void roseService() {
        if (roseWaitKey == 0) return;
        switch (roseStep) {
            case ROSE_WAIT:
                if (roseOpen) {
                    look(roseBufX, roseBufY);
                    roseBufX = roseBufY = 0;
                    roseStep = ROSE_CLICK;
                    roseAt = now + ROSE_SETTLE;
                } else if (now >= roseAt) {
                    roseEnd();                           // no rose came (dead, a menu): nothing to pick
                }
                break;
            case ROSE_CLICK:
                if (now < roseAt) break;
                if (!roseOpen) {
                    roseEnd();                           // the game closed it: a click now would fire
                    break;
                }
                tap(LMB, 0);
                roseStep = ROSE_LET_GO;
                roseAt = now + minHold() + ROSE_SETTLE;  // the click is read while Q / T is still down
                break;
            default:
                if (now >= roseAt) roseEnd();
                break;
        }
    }

    private void roseEnd() {
        if (roseWaitKey != 0) release(roseWaitKey, OWN_ROSE);
        roseWaitKey = 0;
        roseStep = ROSE_IDLE;
    }

    /** Touches that went down while the rose hid the controls act now, from where they are. */
    private void wakeTouches() {
        for (int i = 0; i < tracks.size(); i++) {
            Track t = tracks.valueAt(i);
            if (!t.heldBack || t.kind != T_IGNORE) continue;
            t.heldBack = false;
            t.x0 = t.lx = t.ax = t.x;
            t.y0 = t.ly = t.ay = t.y;
            t.t0 = now;
            t.travel = 0;
            Btn b = hit(t.x, t.y);
            if (b != null) buttonDown(t, b);
            else zoneDown(t);
        }
    }

    private void scoreUp() {
        if (!scoreLatched) return;
        scoreLatched = false;
        release(TAB, OWN_SCORE);
    }

    private void setDrawer(boolean open) {
        if (open == drawerOpen) return;
        drawerOpen = open;
        if (open) {
            // the panel covers the left thumb: the stick's keys go up (locks stay latched)
            if (stick != null) {
                stick.kind = T_IGNORE;
                stick = null;
            }
            setStickKeys(0, false);
            fanTrack = null;
            chipsTrack = null;
            questionShown = false;
        }
        layout();
    }

    private void keyboard() {
        Context c = getContext();
        if (c instanceof GameActivity) ((GameActivity) c).showKeyboard();
    }

    /** A chat key, then the Android keyboard once the key is up. */
    private void chat(int code) {
        tap(code, 0);
        keyboardAt = now + minHold() + 60;
    }

    // MORE
    /** The cell at a column and row now: CL_*, CL_SLOT + slot or CL_SEAT + seat; 0 when it is empty. */
    private int cell(int col, int row) {
        int kind = kind();
        boolean slots = kind == 2 || kind == 4 || (kind == 3 && bit(pw, 8));
        boolean seats = kind == 3 && !bit(pw, 8);
        switch (row) {
            case 0:
                return CL_MENU + col;
            case 1:
                return col == 2 && !bit(cw, 13) ? 0 : CL_ALL + col;
            case 2:
                if (col == 1 && (bit(cw, 13) || bit(cw, 11))) return 0;
                if (col == 2 && !((bit(cw, 13) || bit(cw, 12) || bit(cw, 11)) && alive())) return 0;
                return CL_CMDR + col;
            case 3:
            case 4: {
                if (row == 4 && col == 3) {
                    if (kind == 2 || kind == 4 || bit(pw, 8)) return CL_NEXT;
                    return sit == CAR && bit(pw, 9) ? CL_HORN : 0;
                }
                if (row == 4 && col == 4) {
                    if (kind == 2 && !bit(pw, 14)) return CL_DROP;
                    return seats && bit(ww, 3) ? CL_RELOAD : 0;
                }
                int n = row == 3 ? col : 5 + col;        // slots 1-8, seats 0-7
                if (slots && bit(cw, n + 1)) return CL_SLOT + n + 1;
                if (seats && bit(sw, n)) return CL_SEAT + n;
                return 0;
            }
            case 5:
                if (col == 0) return CL_CONSOLE;
                if (controlMap == 4 && col == 1) return CL_RAMP_UP;     // the LCAC ramp
                if (controlMap == 4 && col == 2) return CL_RAMP_DOWN;
                if (col == 1) return CL_SWIPE;                          // (the sea's ramp cells came before)
                if (col == 3) return CL_GYRO;
                if (col == 4) return CL_EDIT;
                return 0;
            default:
                return 0;
        }
    }

    private int cellAt(float x, float y) {
        for (int row = 0; row < CELL_Y.length; row++) {
            if (Math.abs(y - CELL_Y[row] * h) > 0.05f * h) continue;
            for (int col = 0; col < CELL_X.length; col++)
                if (Math.abs(x - CELL_X[col] * w) <= 0.033f * w) return cell(col, row);
        }
        return 0;
    }

    /** MORE offers the cell now (MORE's own grid decides). */
    private boolean cellShown(int cl) {
        for (int row = 0; row < CELL_Y.length; row++)
            for (int col = 0; col < CELL_X.length; col++) if (cell(col, row) == cl) return true;
        return false;
    }

    /** A cell's label on one line, for a button the player added from it. */
    private String cellLabel(int cl) {
        if (cl > CL_SLOT && cl <= CL_SLOT + 8) return cl - CL_SLOT == slot() ? "MODE" : SLOT_NAMES[cl - CL_SLOT];
        if (cl >= CL_SEAT && cl < CL_SEAT + 8) return SEAT_LABELS[cl - CL_SEAT];
        switch (cl) {
            case CL_ALL: return "ALL CHAT";
            case CL_TEAM: return "TEAM CHAT";
            case CL_SQUAD: return "SQD CHAT";
            case CL_CMDR: return bit(cw, 11) ? CELL_LABELS[cl] : "SQUADS";
            default: return cl > 0 && cl < CELL_LABELS.length ? CELL_LABELS[cl] : "";
        }
    }

    private void cellDown(Track t, int cell) {
        t.kind = T_CELL;
        haptic();
        if (cellAct(t, cell)) setDrawer(false);
    }

    /** What a MORE cell, or a button the player added from one, does; false: the drawer stays open. */
    private boolean cellAct(Track t, int cell) {
        boolean close = true;
        if (cell > CL_SLOT && cell <= CL_SLOT + 8) {
            pickSlot(cell - CL_SLOT);
        } else if (cell >= CL_SEAT && cell < CL_SEAT + 8) {
            pickSeat(cell - CL_SEAT);
        } else {
            switch (cell) {
                case CL_MENU: tap(ESC, 0); break;
                case CL_MAP: tap(KM, 0); break;
                case CL_MAP_ZOOM: tap(KN, 0); break;
                case CL_3D: tap(ALT, 0); break;
                case CL_SCORE:
                    // Tab stays down until the next touch anywhere
                    hold(TAB, OWN_SCORE, 0);
                    scoreLatched = true;
                    break;
                case CL_ALL: chat(KJ); break;
                case CL_TEAM: chat(KK); break;
                case CL_SQUAD: chat(KL); break;
                case CL_KEYS: keyboard(); break;
                case CL_ENTER: tap(ENTER, 0); break;
                case CL_CMDR: tap(CAPS, 0); break;
                case CL_NEW_SQUAD: tap(INSERT, 0); break;
                case CL_SQ_ROSE:
                    // the same finger steers the squad rose
                    hold(KT, t.owner, 0);
                    t.act = A_ROSE;
                    t.key = KT;
                    t.drag = D_ROSE;
                    break;
                case CL_YES: tap(PG_UP, 0); break;
                case CL_NO: tap(PG_DN, 0); break;
                case CL_NEXT: tap(KF, 0); break;
                case CL_HORN:
                    hold(LMB, t.owner, 0);
                    close = false;
                    break;
                case CL_DROP: tap(KG, 0); break;
                case CL_RELOAD: tap(KR, 0); break;
                case CL_CONSOLE: chat(GRAVE); break;
                case CL_RAMP_UP:
                    hold(UP, t.owner, 0);
                    close = false;
                    break;
                case CL_RAMP_DOWN:
                    hold(DOWN, t.owner, 0);
                    close = false;
                    break;
                // posted: down() and onTouchEvent still finish this touch first
                case CL_EDIT: post(this::startPropsMode); break;
                case CL_GYRO: post(this::toggleGyroPanel); break;
                case CL_SWIPE: post(this::toggleSwipePanel); break;
                default:
                    break;
            }
        }
        return close;
    }

    // the slot fan and the seat chips open beside the control that opened them (its anchor is held while they
    // are open); at the default places the offsets are exactly 0, so they sit where they always did
    private Btn fanAnchor() { return fanTrack != null && fanTrack.btn != null ? fanTrack.btn : bUpper; }

    private float petalX(int s) {
        Btn o = fanAnchor();
        if (o.x <= 0.5f * w) return PETAL_X[s] * w + (o.x - bUpper.fx * w);
        return o.x - (PETAL_X[s] * w - bUpper.fx * w);             // on the right half the fan opens to the left
    }

    private float petalY(int s) {
        Btn o = fanAnchor();
        return PETAL_Y[s] * h + Math.max(-0.29f * h, Math.min(0.43f * h, o.y - bUpper.fy * h));
    }

    private int petalAt(float x, float y) {
        float r = 0.05f * h * 1.3f;
        for (int s = 1; s <= 8; s++) {
            if (!bit(cw, s)) continue;
            float dx = x - petalX(s), dy = y - petalY(s);
            if (dx * dx + dy * dy <= r * r) return s;
        }
        return 0;
    }

    private Btn chipAnchor() { return chipsTrack != null && chipsTrack.btn != null ? chipsTrack.btn : bSeat; }

    private float chipX(int i) {
        Btn o = chipAnchor();
        if (o.x >= ZONE_X * w) return (0.685f - 0.05f * i) * w + (o.x - bSeat.fx * w);
        return o.x + (bSeat.fx * w - (0.685f - 0.05f * i) * w);    // on the left the row runs right
    }

    private float chipY() {
        Btn o = chipAnchor();
        return Math.max(0.045f * h, Math.min(0.955f * h, 0.065f * h + (o.y - bSeat.fy * h)));
    }

    private int chipAt(float x, float y) {
        float r = 0.045f * h * 1.3f;
        for (int i = 0; i < 8; i++) {
            if (!bit(sw, i)) continue;
            float dx = x - chipX(i), dy = y - chipY();
            if (dx * dx + dy * dy <= r * r) return i;
        }
        return -1;
    }

    // HUD screens: tap to click where the finger is
    private void placeHud(float x, float y) {
        GameActivity.placeHudPointer(x / Math.max(1f, w), y / Math.max(1f, h));
    }

    /** The pointer goes under the finger at once; nothing is pressed yet (see hudTrack). */
    private void hudPointDown(Track t) {
        t.kind = T_POINT;
        hudTrack = t;
        placeHud(t.x, t.y);
        hudRight = rclickArmed;
        rclickArmed = false;
        hudAiming = false;
        hudLong = false;
        hudDownAt = now;
    }

    /** A finger that moves aims: the pointer sits above it, where the finger does not cover it or the item. */
    private void hudPointMove(Track t) {
        if (t != hudTrack) return;
        if (!hudAiming && t.travel >= TAP_MOVE * h) hudAiming = true;
        if (hudAiming) placeHud(t.x, Math.max(0f, t.y - HUD_AIM_OFFSET * h));
        else placeHud(t.x, t.y);
    }

    /** The lift clicks where the pointer is: left, or right after R-CLICK. After a hold (the order menu is
     *  open) only a lift after a slide clicks, picking the order under the pointer. */
    private void hudPointUp(Track t) {
        if (t != hudTrack) return;
        hudTrack = null;
        if (hudLong && !hudAiming) return;
        hudClick(hudLong ? LMB : hudRight ? RMB : LMB, 90);   // the pointer's move reaches the game first
    }

    private void hudClick(int button, long delay) {
        if (hudBtn != 0) return;
        // the order menus open on a right click over the squad screen's map (HUD mode 17, the squad leader's)
        // or the commander screen's (15); the log says where right clicks went
        if (button == RMB) GameActivity.log("[touch] right click on HUD mode " + hudMode);
        hudBtn = button;
        hudPressed = false;
        hudLifted = true;
        hudPressAt = now + delay;
    }

    /** The click's press, then its release once the minimum hold has passed; a still hold right-clicks. */
    private void hudPointService() {
        if (hudTrack != null && !hudLong && !hudAiming && hudBtn == 0 && now - hudDownAt >= HUD_LONG_MS) {
            hudLong = true;
            haptic();
            hudClick(RMB, 0);
            hudTrack.x0 = hudTrack.x;                     // a slide from here aims at the order menu
            hudTrack.y0 = hudTrack.y;
            hudTrack.travel = 0f;
        }
        if (hudBtn == 0 || hudPressed || now < hudPressAt) return;
        hudPressed = true;
        // a right click goes straight to the HUD screen: as a right mouse button it never opened the order
        // menus on a phone (the engine's bf2AndroidHudRightClick)
        if (hudBtn == RMB && GameActivity.hudRightClick()) {
            hudBtn = 0;
            return;
        }
        hold(hudBtn, OWN_HUD, 0);
        if (hudLifted) {
            release(hudBtn, OWN_HUD);
            hudBtn = 0;
        }
    }

    // the left stick
    /** Deflection in stick radii. */
    private float stickR() { return STICK_R * h * stickRadius; }

    private int stickAlpha(int a) { return alphaAt(a, settings.opacity * stickAlphaPct / 100); }

    private float sprintOn() { return stickSprintPct / 100f; }

    /** Where a raw deflection stops blocking a new sprint after FIRE / AIM ended one (0.8 R at the default). */
    private float sprintResetMag() { return Math.min(0.8f, sprintOn() - 0.1f); }

    /** A touch may take the stick: anywhere in the left zone, or only inside the ring (the Zone setting). */
    private boolean stickZoneOk(float x, float y) {
        if (!stickCircleOnly) return true;
        float dx = x - stickHomeX * w, dy = y - stickHomeY * h;
        float r = 1.3f * stickR();
        return dx * dx + dy * dy <= r * r;
    }

    /** The stick's centre for a touch: where it landed (floating) or its own place (fixed). */
    private void stickAnchor(Track t) {
        if (stickFixed) {
            t.ax = stickHomeX * w;
            t.ay = stickHomeY * h;
        } else {
            t.ax = t.x;
            t.ay = t.y;
        }
    }

    private float stickDeflection(Track t) {
        float r = stickR();
        float dx = (t.x - t.ax) / r, dy = (t.y - t.ay) / r;
        return (float) Math.sqrt(dx * dx + dy * dy);
    }

    private void stickDown(Track t) {
        if (stick != null && stick != t) stick.kind = T_IGNORE;   // the newest left thumb drives
        unlockRun();                                              // a new left touch ends RUN (not CRUISE/THR)
        stick = t;
        t.kind = T_STICK;
        stickAnchor(t);
        sector = -1;
        stickMap();
    }

    private void stickMove(Track t) {
        if (!stickFixed) slide(t, 1.6f * stickR());           // a floating base follows the thumb beyond 1.6 R
        if (t == stick) stickMap();
    }

    private void stickUp(Track t) {
        if (t != stick) return;
        // lifting in the notch above the base latches the lock; it holds W before the stick lets go of it
        int kind = lockKind();
        if (kind != LOCK_NONE && stickAutoLock && settings.forwardLock && inNotch(t)) latch(kind);
        stick = null;
        stickMap();
    }

    private boolean inNotch(Track t) {
        float r = stickR();
        float dx = t.x - t.ax, dy = t.y - (t.ay - 1.4f * r);
        return dx * dx + dy * dy <= 0.35f * r * 0.35f * r;
    }

    /** The stick's keys from its deflection in this situation, with hysteresis against the keys it held. */
    private void stickMap() {
        Track t = stick;
        int sm = stickMode();
        int old = stickMask, mask = 0;
        if (t != null && !drawerOpen && sm != SM_NONE) {
            float r = stickR();
            float nx = (t.x - t.ax) / r, ny = (t.ay - t.y) / r;          // up is positive
            float mag = (float) Math.sqrt(nx * nx + ny * ny);
            float raw = mag;                                             // the sprint threshold is a real deflection
            float rny = ny;                                              // the real vertical push (the ladder skid)
            float ang = (float) Math.toDegrees(Math.atan2(nx, ny));      // 0 up, 90 right, -90 left
            float dz = stickDeadPct / 100f;
            if (stickInstant) {
                // INSTANT: past a tiny edge (the dead zone, at least 6 % R) the push is full in its direction, as
                // with the keys: throttle, brake, turn and the helicopter's controls all at their maximum
                float edge = Math.max(dz, STICK_EDGE_MIN);
                stickLive = raw > (stickLive ? Math.max(0.02f, edge - 0.03f) : edge);
                if (stickLive) {
                    float m = Math.max(Math.abs(nx), Math.abs(ny));
                    nx /= m;
                    ny /= m;
                    mag = 1f;
                } else {
                    nx = 0f;
                    ny = 0f;
                    mag = 0f;
                }
            } else if (dz != STICK_DZ0) {
                // dead zone: nothing inside it, then [dz, 1] runs onto [engage threshold, 1] of the key maps
                float m2 = mag < dz ? 0f : STICK_DZ0 + (mag - dz) * (1f - STICK_DZ0) / (1f - dz);
                if (mag > 0f) {
                    nx *= m2 / mag;
                    ny *= m2 / mag;
                }
                mag = m2;
            }
            if (raw < sprintResetMag()) sprintBlocked = false;
            switch (sm) {
                case SM_MOVE: case SM_FREE: case SM_GLIDE:
                    mask = sectorKeys(mag, ang);
                    if (sm == SM_MOVE && stickAutoSprint && !sprintBlocked && (mask & K_W) != 0 && fullForward(old, raw, ang)) mask |= K_SHIFT;
                    break;
                case SM_CLIMB:
                    if (axis(old, K_W, ny, 0.25f, 0.20f)) mask |= K_W;
                    if (axis(old, K_S, -ny, 0.25f, 0.20f)) mask |= K_S;
                    if ((mask & K_S) != 0 && axis(old, K_SHIFT, -rny, 0.95f, 0.88f)) mask |= K_SHIFT;   // ladder skid
                    break;
                case SM_DRIVE:
                    if (axis(old, K_W, ny, 0.30f, 0.24f)) mask |= K_W;
                    if (axis(old, K_S, -ny, 0.30f, 0.24f)) mask |= K_S;
                    if (axis(old, K_A, -nx, 0.30f, 0.24f)) mask |= K_A;
                    if (axis(old, K_D, nx, 0.30f, 0.24f)) mask |= K_D;
                    break;
                case SM_JET:
                    if (axis(old, K_W, ny, 0.22f, 0.18f)) mask |= K_W;                 // throttle up
                    if (axis(old, K_S, -ny, 0.30f, 0.24f)) mask |= K_S;                // throttle down, air brake
                    if (axis(old, K_A, -nx, 0.30f, 0.24f)) mask |= K_A;                // rudder
                    if (axis(old, K_D, nx, 0.30f, 0.24f)) mask |= K_D;
                    if (stickAutoSprint && (mask & K_W) != 0 && fullForward(old, raw, ang)) mask |= K_SHIFT;   // afterburner
                    break;
                case SM_HELI: {
                    // centred sends nothing: BF2's vertical regulator then holds the height. BF2 reads W/S
                    // (collective) and A/D (yaw) as on or off, so a part push pulses the key and a full push
                    // holds it; a push that is mostly one way leaves the other axis alone. With pedals UP and
                    // DOWN climb: the stick only turns, and its vertical offset cannot cancel the yaw
                    float vx = nx, vy = pedalMode ? 0f : ny;
                    if (Math.abs(vx) > 1.8f * Math.abs(vy)) vy = 0;
                    else if (Math.abs(vy) > 1.8f * Math.abs(vx)) vx = 0;
                    if (altitudeHold()) heliClimb = vy;          // the climb rate; heliCollective presses W/S
                    else if (heliPulse(vy, 0.25f, 0)) mask |= vy > 0 ? K_W : K_S;
                    if (heliPulse(vx, 0.30f, 210)) mask |= vx > 0 ? K_D : K_A;
                    break;
                }
                default:
                    break;
            }
            if (pedalMode && (sm == SM_DRIVE || sm == SM_JET)) mask &= ~(K_W | K_S | K_SHIFT);   // the pedals own them
        } else {
            sector = -1;
            stickLive = false;
            heliClimb = 0;
        }
        // pulling back ends CRUISE and THR
        if ((mask & K_S) != 0 && (lock == LOCK_CRUISE || lock == LOCK_THR)) unlock();
        // a held crouch would keep the soldier from sprinting
        if ((mask & K_SHIFT) != 0 && (old & K_SHIFT) == 0 && sit == FOOT) setCrouchLatch(false);
        setStickKeys(mask, true);
    }

    /** A helicopter stick axis: off inside the dead zone, then pulses of the key over a 420 ms period whose
     *  share grows with the push (at least the shortest press), held from 85 % of the way out. */
    private boolean heliPulse(float v, float dead, long phase) {
        float a = Math.abs(v);
        if (a < dead) return false;
        float u = Math.min(1f, (a - dead) / (0.85f - dead));
        final long period = 420;
        long on = Math.max(minHold() + 20, (long) (u * period));
        if (u >= 0.999f || on >= period - 80) return true;
        return (now + phase) % period < on;
    }

    private static boolean axis(int old, int bit, float v, float on, float off) {
        return (old & bit) != 0 ? v > off : v > on;
    }

    /** 8 sectors of 45 deg with 6 deg of hysteresis; engaged from 0.22 R, released below 0.18 R. */
    private int sectorKeys(float mag, float ang) {
        if (mag < (sector >= 0 ? 0.18f : 0.22f)) {
            sector = -1;
            return 0;
        }
        if (sector < 0 || Math.abs(angleDiff(ang, sector * 45f)) > 22.5f + 6f)
            sector = (Math.round(ang / 45f) % 8 + 8) % 8;
        return SECTOR_KEYS[sector];
    }

    private static float angleDiff(float a, float b) {
        float d = a - b;
        while (d > 180f) d -= 360f;
        while (d < -180f) d += 360f;
        return d;
    }

    /** Full forward: the sprint threshold (95 % R by default) within 30 deg of straight up (held down to 7 % less
     *  and 36 deg). */
    private boolean fullForward(int old, float mag, float ang) {
        float on = sprintOn();
        return (old & K_SHIFT) != 0 ? mag >= on - 0.07f && Math.abs(ang) <= 36f : mag >= on && Math.abs(ang) <= 30f;
    }

    /** keepPress: a key the stick wanted but that never got down still goes down once (a flick). */
    private void setStickKeys(int mask, boolean keepPress) {
        stickKey(KW, (mask & K_W) != 0, keepPress);
        stickKey(KA, (mask & K_A) != 0, keepPress);
        stickKey(KS, (mask & K_S) != 0, keepPress);
        stickKey(KD, (mask & K_D) != 0, keepPress);
        stickKey(SHIFT, (mask & K_SHIFT) != 0, keepPress);
        stickMask = mask;
    }

    private void stickKey(int code, boolean on, boolean keepPress) {
        if (on) hold(code, OWN_STICK, 0);
        else if (keepPress) release(code, OWN_STICK);
        else drop(code, OWN_STICK);
    }

    /** RUN = W + LeftShift held, CRUISE and THR = W held, until unlocked. */
    private void latch(int kind) {
        lock = kind;
        hold(KW, OWN_LOCK, 0);
        if (kind == LOCK_RUN) {
            setCrouchLatch(false);
            hold(SHIFT, OWN_LOCK, 0);
        }
        haptic();
    }

    private void unlock() {
        if (lock == LOCK_NONE) return;
        lock = LOCK_NONE;
        drop(KW, OWN_LOCK);
        drop(SHIFT, OWN_LOCK);
    }

    private void unlockRun() {
        if (lock == LOCK_RUN) unlock();
    }

    /** The pedals hold W, S and Shift as OWN_PEDAL, counted again every frame from the fingers on them, and only
     *  while the player still drives (a seat change lets go before the situation follows); a helicopter with
     *  altitude hold gets a climb push instead. keepPress: as in setStickKeys, but only while the pedals still
     *  drive: once they do not, a press still waiting for its gap is dropped, so leaving a seat takes no step. */
    private void pedals(boolean keepPress) {
        boolean gate = editor == null && mode == MODE_PLAY && pedalMode && kind() == 3 && bit(pw, 7) && alive();
        boolean gas = false, brake = false, boost = false;
        for (int i = 0; gate && i < tracks.size(); i++) {
            Track t = tracks.valueAt(i);
            if (t.kind != T_BUTTON || t.act != A_PEDAL || t.stale) continue;
            if (t.key == KW) gas = true;
            else if (t.key == KS) brake = true;
            else if (t.key == SHIFT) boost = true;
        }
        // the same test as heliCollective: in any frame only one of OWN_ALT and OWN_PEDAL presses W / S
        boolean climb = gate && sit == HELI && altitudeHold() && !drawerOpen;
        pedalClimb = climb ? TouchLayout.pedalClimb(gas, brake) : 0f;
        int mask = gate && !climb ? TouchLayout.pedalKeys(sit == JET ? 1 : sit == HELI ? 2 : 0, gas, brake, boost) : 0;
        boolean keep = keepPress && gate && !climb;
        pedalKey(KW, TouchLayout.K_W, mask, keep && !brake);   // BRAKE wins over a quick GAS still waiting, too
        pedalKey(KS, TouchLayout.K_S, mask, keep);
        pedalKey(SHIFT, TouchLayout.K_SHIFT, mask, keep);
    }

    /** keepPress: a quick press that never got down still goes down once (release queues it) and pedalWaits
     *  remembers it; otherwise the key drops, and so does the press it remembers: once lifted, a finger's waiting
     *  press belongs to no owner that drop() could take it from. */
    private void pedalKey(int code, int bit, int mask, boolean keepPress) {
        Key k = keys[code];
        if ((mask & bit) != 0) {
            hold(code, OWN_PEDAL, 0);
        } else if (keepPress) {
            if (k != null && (k.owners & OWN_PEDAL) != 0 && !k.sent) pedalWaits |= bit;
            release(code, OWN_PEDAL);
        } else {
            if ((pedalWaits & bit) != 0 && k != null) k.queued = false;   // before drop(), whose pump would send it
            drop(code, OWN_PEDAL);
        }
        k = keys[code];
        if (k == null || !k.queued) pedalWaits &= ~bit;
    }

    // aiming
    /** Tanks, APCs, AA, cars, boats, gunners and emplacements: where the touch aim drives a turret. */
    private boolean groundVehicleSit() { return sit == TANK || sit == CAR || sit == GUNNER || sit == BOAT; }

    private void clearPending() {
        gyroPendX = gyroPendY = 0f;
        for (int i = 0; i < tracks.size(); i++) {
            Track t = tracks.valueAt(i);
            t.pendX = 0f;
            t.pendY = 0f;
        }
    }

    private void drag(Track t) {
        switch (t.drag) {
            case D_LOOK:
                // the soldier's view is an accumulated angle: a drag maps 1:1
                if (!roseOverlay) {
                    float k = LOOK_SPEED * settings.look / 100f * 2.625f / density;
                    if (bit(ww, 2)) k = k * settings.zoomLook / 100f;
                    float ddx = (t.x - t.lx) * k * swipeSens(false), ddy = (t.y - t.ly) * k * swipeSens(true);
                    if (groundVehicleSit()) {
                        t.pendX += ddx;                   // a turret: this frame's part goes out cut (sticks())
                        t.pendY += ddy;
                    } else if (ddx != 0f || ddy != 0f) {
                        look(ddx, ddy);
                    }
                }
                break;
            case D_AIM:
                // a turret follows the finger 1:1 and stops with it: the finger's own movement of this frame, no
                // stick that keeps turning while it is held, no carry; sticks() cuts it to the engine's limit
                if (!roseOverlay) {
                    float k = LOOK_SPEED * 2.625f / density * settings.turret / 100f;
                    if (bit(ww, 2)) k = k * settings.zoomLook / 100f;
                    t.pendX += (t.x - t.lx) * k * swipeSens(false);
                    t.pendY += (t.y - t.ly) * k * swipeSens(true) * settings.turretVertical / 100f;
                }
                break;
            case D_CAM:
                slide(t, 1.4f * AIM_R * h);               // aviation's free look stays a stick: the anchor follows
                break;
            case D_FLIGHT:
                slide(t, 1.5f * FLIGHT_R * h);
                break;
            case D_ROSE: {
                // a fixed gain (the rose's size does not follow the look setting); held back until the
                // game shows the rose, so a quick flick does not turn the view instead
                float k = LOOK_SPEED * 2.625f / density;
                t.bufX += (t.x - t.lx) * k;
                t.bufY += (t.y - t.ly) * k;
                if (roseOpen) {
                    look(t.bufX, t.bufY);
                    t.bufX = t.bufY = 0;
                }
                break;
            }
            default:
                break;
        }
    }

    private static void slide(Track t, float max) {
        float dx = t.x - t.ax, dy = t.y - t.ay;
        float d = (float) Math.sqrt(dx * dx + dy * dy);
        if (d > max) {
            t.ax = t.x - dx * max / d;
            t.ay = t.y - dy * max / d;
        }
    }

    private static void look(float dx, float dy) {
        if (dx != 0 || dy != 0) GameActivity.mouse(0, MotionEvent.ACTION_MOVE, dx, dy, true);
    }

    private boolean rateActive;

    /** The rate sticks, every display frame. BF2 turns turrets, vehicle cameras and aircraft by the mouse
     *  delta of each tick, capped, and only while new delta arrives: a held deflection sends a steady
     *  stream, full deflection being input 1.0 per engine tick at the measured frame rate. */
    private void sticks() {
        if (sit == HELI && stick != null && !drawerOpen) stickMap();   // the collective and yaw pulses run on time
        heliCollective();
        if (dpadTrack != null) dpadUpdate(dpadTrack);     // a closing drawer or a gone finger must not hold a key
        boolean cam = false, any = false;
        Track flightTrack = null;
        for (int i = 0; i < tracks.size(); i++) {
            int d = tracks.valueAt(i).drag;
            if (d == D_CAM) cam = true;
            if (d == D_FLIGHT) flightTrack = tracks.valueAt(i);
            if (d == D_AIM || d == D_CAM || d == D_FLIGHT || d == D_RLOOK || (d == D_LOOK && groundVehicleSit())) any = true;
        }
        boolean tilt = heliTilt();
        if (tilt) any = true;
        boolean padLook = padDeflected(padRX, padRY);
        if (padLook) any = true;
        if (gyroPendX != 0f || gyroPendY != 0f) any = true;
        if (!any || (roseOverlay && !padLook)) {
            rateActive = false;
            restX = restY = 0;
            clearPending();
            return;
        }
        if (!rateActive) {
            rateActive = true;
            lastStick = now;
            return;
        }
        float dt = Math.min(0.1f, Math.max(0f, (now - lastStick) / 1000f));
        lastStick = now;
        float vx = 0, vy = 0;
        float rvx = 0, rvy = 0;                                           // the look stick's rate in a ground vehicle
        for (int i = 0; i < tracks.size() && !roseOverlay; i++) {
            Track t = tracks.valueAt(i);
            float bx = vx, by = vy;                                       // this touch's part gets the situation's gain
            if (t.drag == D_CAM) {
                float perTick = sit == HELI ? TICK_HELI : TICK_JET;
                float rate = perTick * fps * settings.turret / 100f;      // counts per second at full deflection
                float dx = t.x - t.ax, dy = t.y - t.ay;
                float d = (float) Math.sqrt(dx * dx + dy * dy);
                float u = Math.max(0f, Math.min(1f, (d - AIM_DEAD * h) / (AIM_SPAN * h)));
                if (u > 0 && d > 0) {
                    float f = (0.15f * u + 0.85f * u * u) * rate / d;        // along the deflection
                    vx += dx * f;
                    vy += dy * f * settings.turretVertical / 100f;
                }
            } else if (t.drag == D_FLIGHT && !cam && !tilt) {              // free look holds the stick
                float rate = (sit == HELI ? TICK_HELI : TICK_JET) * fps * settings.flight / 100f;
                float r = FLIGHT_R * h;
                float nx = (t.x - t.ax) / r, ny = (t.y - t.ay) / r;
                float len = (float) Math.sqrt(nx * nx + ny * ny);
                if (len > 1f) {
                    nx /= len;
                    ny /= len;
                }
                vx += flightCurve(nx) * rate;
                // a helicopter lowers its nose on mouse down, a jet on mouse up: pushed up = nose down for both
                vy += flightCurve(ny) * rate * (settings.invertFlight ? -1f : 1f) * (sit == HELI ? -1f : 1f);
            }
            if (t.drag == D_RLOOK) {
                // pushed and held: the view keeps turning, slowly near the centre and fast at the rim
                float r = rlsR();
                float nx = (t.x - rlsHomeX * w) / r, ny = (t.y - rlsHomeY * h) / r;
                float len = (float) Math.sqrt(nx * nx + ny * ny);
                float dzr = rlsDeadPct / 100f;
                if (len > dzr && len > 0f) {
                    float u = Math.min(1f, (len - dzr) / (1f - dzr));
                    float g = 0.10f * u + 0.90f * u * u;             // progressive: fine near the centre, fast at the rim
                    float rate = RLS_DEG_PER_S * GYRO_COUNTS_PER_DEG * g;      // counts per second at 1.0x
                    if (bit(ww, 2)) rate = rate * settings.zoomLook / 100f;
                    if (groundVehicleSit()) {            // a turret: counted per frame and cut with the swipe below
                        rvx += nx / len * rate * rlsSensX;
                        rvy += ny / len * rate * rlsSensY;
                    } else {
                        vx += nx / len * rate * rlsSensX;
                        vy += ny / len * rate * rlsSensY;
                    }
                }
            }
            if (t.drag == D_AIM || t.drag == D_CAM || t.drag == D_FLIGHT) {
                vx = bx + (vx - bx) * swipeSens(false);
                vy = by + (vy - by) * swipeSens(true);
            }
        }
        if (tilt && !cam && !roseOverlay) {
            float[] v = tiltCommand(flightTrack, dt);                     // the gamepad's right stick too
            vx += v[0];
            vy += v[1];
        } else if (padLook) {
            float[] v = padLookRate();
            vx += v[0];
            vy += v[1];
        }
        // a ground vehicle's swipe: what the fingers moved this frame goes out once, cut to the limit; the excess is
        // dropped, not kept, so the turret never turns on after the finger has stopped
        float px = rvx * dt + gyroPendX, py = rvy * dt + gyroPendY;      // the look stick and the gyroscope too
        gyroPendX = gyroPendY = 0f;
        for (int i = 0; i < tracks.size(); i++) {
            Track t = tracks.valueAt(i);
            px += t.pendX;
            py += t.pendY;
            t.pendX = 0f;
            t.pendY = 0f;
        }
        if (!roseOverlay && (px != 0f || py != 0f)) {
            float cap = maxVehicleSwipeDelta * settings.turret / 100f;
            px = Math.max(-cap, Math.min(cap, px));
            py = Math.max(-cap, Math.min(cap, py));
        } else {
            px = py = 0f;
        }
        if (px == 0f && py == 0f && vx == 0f && vy == 0f) {               // nothing moves: no tail either
            restX = restY = 0f;
            return;
        }
        restX += vx * dt + px;
        restY += vy * dt + py;
        int sx = (int) restX, sy = (int) restY;                           // whole counts; the rest waits
        restX -= sx;
        restY -= sy;
        if (sx != 0 || sy != 0) GameActivity.mouse(0, MotionEvent.ACTION_MOVE, sx, sy, true);
    }

    /** Tilt mode flies the pilot's helicopter by attitude: the right stick sets the pitch and roll it leans
     *  to (up to the launcher's angle; pushed up = nose down unless the flight stick is inverted) and a
     *  released stick levels it, so it hovers. BF2 turns an aircraft by the mouse delta of each tick, so the
     *  pad sends what a pilot's hand would: a correction toward the wanted angle, damped by the turn rate. */
    private boolean heliTilt() {
        if (sit != HELI || !settings.heliTilt || !attValid || !bit(pw, 7)) return false;
        if (tiltGaveUp) {
            // upside down or spinning: the stick is a plain rate stick until the helicopter is near level
            if (Math.abs(attPitch) < 15f && Math.abs(attRoll) < 15f) tiltGaveUp = false;
            return false;
        }
        if (Math.abs(attPitch) > 60f || Math.abs(attRoll) > 60f) {
            tiltGaveUp = true;
            return false;
        }
        return true;
    }

    /** Mouse counts per second for the tilt controller, X then Y. */
    private float[] tiltCommand(Track t, float dt) {
        float maxTilt = settings.heliTiltMax;
        float wantP = 0f, wantR = 0f;
        if (t != null) {
            float r = FLIGHT_R * h;
            float nx = (t.x - t.ax) / r, ny = (t.y - t.ay) / r;
            float len = (float) Math.sqrt(nx * nx + ny * ny);
            if (len > 1f) {
                nx /= len;
                ny /= len;
            }
            wantR = tiltCurve(nx) * maxTilt;                              // right = roll right
            wantP = tiltCurve(ny) * maxTilt * (settings.invertFlight ? -1f : 1f);   // up (ny < 0) = nose down
        } else if (padDeflected(padRX, padRY)) {
            wantR = tiltCurve(padRX) * maxTilt;                           // the gamepad's right stick
            wantP = tiltCurve(padRY) * maxTilt * (settings.invertFlight ? -1f : 1f);
        }
        // two steps, so heavy transport helicopters and light attack ones both settle: the lean error asks
        // for a turn rate (2 deg/s per degree, at most 35 deg/s), and the input pushes until the helicopter
        // turns at that rate (input 1.0 per 45 deg/s of rate error, capped at 0.8)
        float gain = settings.flight / 100f;
        float wantRateP = clamp1(2f * (wantP - attPitch), 35f), wantRateR = clamp1(2f * (wantR - attRoll), 35f);
        float uP = clamp1((wantRateP - attPitchRate) / 45f * gain, 0.8f);
        float uR = clamp1((wantRateR - attRollRate) / 45f * gain, 0.8f);
        if (now - heliLogAt >= 1000) {                                    // one line a second for tuning
            heliLogAt = now;
            GameActivity.log(String.format(java.util.Locale.ROOT,
                    "[heli] lean %.1f/%.1f want %.1f/%.1f rate %.1f/%.1f input %.2f/%.2f climb %.1f m/s (want %.1f) stick %s",
                    attPitch, attRoll, wantP, wantR, attPitchRate, attRollRate, uP, uR, vSpeed, heliClimbWant,
                    t != null ? "held" : "free"));
        }
        float rate = TICK_HELI * fps;                                     // counts per second = input 1.0
        // mouse right rolls right; mouse down lowers a helicopter's nose (tiltSignP)
        return new float[] {tiltSignR * uR * rate, tiltSignP * uP * rate};
    }

    // physical controllers: a gamepad is read here (GameActivity hands its events over; the engine never sees
    // them) and turned into the keys and mouse BF2 binds, by situation; a mouse and a keyboard go to the game
    // as they are. Either one hides the touch controls in the automatic setting, until a finger touches.
    private static final float PAD_DEAD = 0.12f, PAD_LOOK = 700f;
    private float padLX, padLY, padRX, padRY, padClimb;
    private boolean padLtDown, padRtDown, padSprint, padHatL, padHatR, padHatU, padHatD;
    private int padWasd;
    private float padCurX = -1, padCurY = -1;
    private long padPointerAt, peripheralAt;
    private final android.util.SparseIntArray padHeld = new android.util.SparseIntArray();

    boolean hidden() {
        return settings.touchMode == TouchSettings.TOUCH_HIDDEN
                || (settings.touchMode == TouchSettings.TOUCH_AUTO && peripheralAt != 0);
    }

    /** A gamepad, mouse or keyboard was used. */
    void peripheralUsed() {
        if (peripheralAt == 0 && settings.touchMode == TouchSettings.TOUCH_AUTO) {
            peripheralAt = SystemClock.uptimeMillis();
            invalidate();
        }
    }

    private static boolean padDeflected(float x, float y) {
        return Math.abs(x) > PAD_DEAD || Math.abs(y) > PAD_DEAD;
    }

    /** Dead zone, then 0.3u + 0.7u^3 (fine aim near the centre). */
    private static float padCurve(float v) {
        float a = Math.abs(v);
        if (a < PAD_DEAD) return 0f;
        float u = Math.min(1f, (a - PAD_DEAD) / (1f - PAD_DEAD));
        return Math.signum(v) * (0.3f * u + 0.7f * u * u * u);
    }

    /** Mouse counts per second for the right stick, as the touch aim and flight sticks send them. */
    private float[] padLookRate() {
        float rate, yScale = 1f;
        switch (sit) {
            case TANK: case CAR: case BOAT: case GUNNER: case PASSENGER:
                rate = TICK_LAND * fps * settings.turret / 100f;
                yScale = settings.turretVertical / 100f;
                break;
            case JET:
                rate = TICK_JET * fps * settings.flight / 100f;
                yScale = settings.invertFlight ? -1f : 1f;
                break;
            case HELI:
                rate = TICK_HELI * fps * settings.flight / 100f;
                yScale = settings.invertFlight ? 1f : -1f;              // pushed up = nose down
                break;
            default:
                rate = PAD_LOOK * settings.look / 100f;
                if (bit(ww, 2)) rate = rate * settings.zoomLook / 100f;
                break;
        }
        if (roseOverlay) {                                              // the rose's pointer
            rate = PAD_LOOK;
            yScale = 1f;
        }
        return new float[] {padCurve(padRX) * rate, padCurve(padRY) * rate * yScale};
    }

    /** Sticks and triggers (and a d-pad reported as a hat). */
    boolean gamepadMotion(MotionEvent e) {
        if (editor != null || propsMode) return true;    // swallowed while EDIT HUD is open
        now = SystemClock.uptimeMillis();
        peripheralUsed();
        padLX = e.getAxisValue(MotionEvent.AXIS_X);
        padLY = e.getAxisValue(MotionEvent.AXIS_Y);
        float rx = e.getAxisValue(MotionEvent.AXIS_Z), ry = e.getAxisValue(MotionEvent.AXIS_RZ);
        if (rx == 0 && ry == 0) {
            rx = e.getAxisValue(MotionEvent.AXIS_RX);
            ry = e.getAxisValue(MotionEvent.AXIS_RY);
        }
        padRX = rx;
        padRY = ry;
        padTrigger(false, Math.max(e.getAxisValue(MotionEvent.AXIS_LTRIGGER), e.getAxisValue(MotionEvent.AXIS_BRAKE)));
        padTrigger(true, Math.max(e.getAxisValue(MotionEvent.AXIS_RTRIGGER), e.getAxisValue(MotionEvent.AXIS_GAS)));
        float hx = e.getAxisValue(MotionEvent.AXIS_HAT_X), hy = e.getAxisValue(MotionEvent.AXIS_HAT_Y);
        padHat(hx < -0.5f, KeyEvent.KEYCODE_DPAD_LEFT);
        padHat(hx > 0.5f, KeyEvent.KEYCODE_DPAD_RIGHT);
        padHat(hy < -0.5f, KeyEvent.KEYCODE_DPAD_UP);
        padHat(hy > 0.5f, KeyEvent.KEYCODE_DPAD_DOWN);
        padLeftStick();
        service();
        invalidate();
        return true;
    }

    private void padHat(boolean on, int code) {
        boolean was = code == KeyEvent.KEYCODE_DPAD_LEFT ? padHatL : code == KeyEvent.KEYCODE_DPAD_RIGHT ? padHatR
                : code == KeyEvent.KEYCODE_DPAD_UP ? padHatU : padHatD;
        if (on == was) return;
        if (code == KeyEvent.KEYCODE_DPAD_LEFT) padHatL = on;
        else if (code == KeyEvent.KEYCODE_DPAD_RIGHT) padHatR = on;
        else if (code == KeyEvent.KEYCODE_DPAD_UP) padHatU = on;
        else padHatD = on;
        padButton(code, on);
    }

    /** RT fires (LMB), LT aims (RMB); in menus and screens RT clicks. */
    private void padTrigger(boolean right, float v) {
        boolean was = right ? padRtDown : padLtDown;
        boolean on = was ? v > 0.35f : v > 0.5f;
        if (on == was) return;
        if (right) padRtDown = on;
        else padLtDown = on;
        int code = right ? LMB : RMB;
        if (on) hold(code, OWN_PAD, 0);
        else release(code, OWN_PAD);
    }

    /** Buttons and the d-pad. */
    boolean gamepadKey(KeyEvent e) {
        if (editor != null || propsMode) return true;
        int action = e.getAction();
        if (action != KeyEvent.ACTION_DOWN && action != KeyEvent.ACTION_UP) return true;
        if (action == KeyEvent.ACTION_DOWN && e.getRepeatCount() > 0) return true;
        now = SystemClock.uptimeMillis();
        peripheralUsed();
        padButton(e.getKeyCode(), action == KeyEvent.ACTION_DOWN);
        service();
        invalidate();
        return true;
    }

    private static final int PAD_WHEEL = -1, PAD_SPRINT = -2;

    private void padButton(int code, boolean down) {
        if (!down) {
            int key = padHeld.get(code, 0);
            padHeld.delete(code);
            if (key > 0) release(key, OWN_PAD);
            return;
        }
        int key = padKeyFor(code);
        if (key == PAD_WHEEL) {
            GameActivity.mouse(0, MotionEvent.ACTION_SCROLL, 0, -1, false);   // the next weapon
        } else if (key == PAD_SPRINT) {
            padSprint = !padSprint;
            padLeftStick();
        } else if (key > 0) {
            padHeld.put(code, key);
            hold(key, OWN_PAD, 0);
        }
    }

    private int padKeyFor(int code) {
        boolean play = mode == MODE_PLAY;
        switch (code) {
            case KeyEvent.KEYCODE_BUTTON_A: return play ? SPACE : LMB;
            case KeyEvent.KEYCODE_BUTTON_B: return play ? CTRL : ESC;
            case KeyEvent.KEYCODE_BUTTON_X: return play ? KR : ENTER;
            case KeyEvent.KEYCODE_BUTTON_Y: return play ? KE : RMB;
            case KeyEvent.KEYCODE_BUTTON_L1: return play ? KQ : 0;
            case KeyEvent.KEYCODE_BUTTON_R1: return play ? (sit == FOOT ? PAD_WHEEL : KF) : 0;
            case KeyEvent.KEYCODE_BUTTON_L2: return RMB;                // pads that report the triggers as buttons
            case KeyEvent.KEYCODE_BUTTON_R2: return LMB;
            case KeyEvent.KEYCODE_BUTTON_THUMBL: return play ? PAD_SPRINT : 0;
            case KeyEvent.KEYCODE_BUTTON_THUMBR: return play ? KC : 0;
            case KeyEvent.KEYCODE_BUTTON_START: return ESC;
            case KeyEvent.KEYCODE_BUTTON_SELECT: return TAB;
            case KeyEvent.KEYCODE_DPAD_UP: return play ? KZ : UP;
            case KeyEvent.KEYCODE_DPAD_DOWN: return play ? KG : DOWN;
            case KeyEvent.KEYCODE_DPAD_LEFT: return play ? KT : KeyEvent.KEYCODE_DPAD_LEFT;
            case KeyEvent.KEYCODE_DPAD_RIGHT: return play ? KM : KeyEvent.KEYCODE_DPAD_RIGHT;
            default: return 0;
        }
    }

    /** The left stick: W/A/S/D on foot and in vehicles (sprint while toggled); in a helicopter in tilt mode,
     *  yaw and the climb rate of the altitude hold. Elsewhere it moves the pointer (padPointer). */
    private void padLeftStick() {
        int want = 0;
        padClimb = 0;
        if (mode == MODE_PLAY && !drawerOpen) {
            float x = padLX, y = padLY;
            if (sit == HELI && altitudeHold()) {
                padClimb = -y;                                          // pushed up = climb
                if (Math.abs(x) > 0.4f) want |= x > 0 ? K_D : K_A;
            } else {
                if (y < ((padWasd & K_W) != 0 ? -0.3f : -0.4f)) want |= K_W;
                if (y > ((padWasd & K_S) != 0 ? 0.3f : 0.4f)) want |= K_S;
                if (x < ((padWasd & K_A) != 0 ? -0.3f : -0.4f)) want |= K_A;
                if (x > ((padWasd & K_D) != 0 ? 0.3f : 0.4f)) want |= K_D;
                if ((want & K_W) != 0 && padSprint && sit == FOOT) want |= K_SHIFT;
            }
        }
        if ((want & (K_W | K_A | K_S | K_D)) == 0) padSprint = false;   // the sprint toggle ends when standing
        final int[] bits = {K_W, K_A, K_S, K_D, K_SHIFT};
        final int[] codes = {KW, KA, KS, KD, SHIFT};
        for (int i = 0; i < bits.length; i++) {
            boolean on = (want & bits[i]) != 0, was = (padWasd & bits[i]) != 0;
            if (on && !was) hold(codes[i], OWN_PAD, 0);
            else if (!on && was) release(codes[i], OWN_PAD);
        }
        padWasd = want;
    }

    /** Menus and in-game screens: either stick moves the pointer (absolute in menus, where the game shows
     *  its cursor; by mouse delta on the spawn and commander screens). */
    private void padPointer() {
        float x = Math.abs(padRX) > Math.abs(padLX) ? padRX : padLX;
        float y = Math.abs(padRY) > Math.abs(padLY) ? padRY : padLY;
        if (!padDeflected(x, y)) {
            padPointerAt = 0;
            return;
        }
        float dt = padPointerAt == 0 ? 0f : Math.min(0.1f, (now - padPointerAt) / 1000f);
        padPointerAt = now;
        float dx = padCurve(x) * 0.9f * h * dt, dy = padCurve(y) * 0.9f * h * dt;
        if (mode == MODE_MENU) {
            if (padCurX < 0) {
                padCurX = w / 2f;
                padCurY = h / 2f;
            }
            padCurX = Math.max(0, Math.min(w - 1, padCurX + dx));
            padCurY = Math.max(0, Math.min(h - 1, padCurY + dy));
            GameActivity.mouse(0, MotionEvent.ACTION_MOVE, padCurX, padCurY, false);
        } else if (dx != 0 || dy != 0) {
            GameActivity.mouse(0, MotionEvent.ACTION_MOVE, dx, dy, true);
        }
    }

    /** Altitude hold, with tilt mode: the left stick's up/down sets a climb rate (up to 8 m/s; centred =
     *  hold the height) and W/S are pulsed by how far the vertical speed is from it, so a helicopter that
     *  leans forward keeps its height instead of sinking. */
    private boolean altitudeHold() {
        return heightValid && heliTilt();
    }

    private void heliCollective() {
        if (editor != null || !altitudeHold() || mode != MODE_PLAY || drawerOpen) {
            if (altHeld) {
                drop(KW, OWN_ALT);
                drop(KS, OWN_ALT);
                altHeld = false;
            }
            return;
        }
        altHeld = true;
        // with pedals the climb is UP / DOWN's (pedals()), or the gamepad's while neither is held: the stick only turns
        float climb = pedalMode ? (pedalClimb != 0 ? pedalClimb : padClimb) : stick != null ? heliClimb : padClimb;
        float push = Math.abs(climb) < 0.25f ? 0f : Math.signum(climb) * Math.min(1f, (Math.abs(climb) - 0.25f) / 0.6f);
        float want = push * 8f;
        heliClimbWant = want;
        float c = clamp1((want - vSpeed) / 2f, 1f);                     // 2 m/s off = the key held
        boolean up = c > 0.08f && duty(c, 0), down = c < -0.08f && duty(-c, 0);
        if (up) hold(KW, OWN_ALT, 0); else release(KW, OWN_ALT);
        if (down) hold(KS, OWN_ALT, 0); else release(KS, OWN_ALT);
    }

    /** Pulses for a share u (0..1) of a 420 ms period, at least the shortest press; held from 0.85. */
    private boolean duty(float u, long phase) {
        final long period = 420;
        long on = Math.max(minHold() + 20, (long) (u * period));
        if (u >= 0.85f || on >= period - 80) return true;
        return (now + phase) % period < on;
    }

    private static float tiltCurve(float v) {
        float a = Math.abs(v);
        if (a < 0.06f) return 0f;
        float u = (a - 0.06f) / 0.94f;
        return Math.signum(v) * (0.4f * u + 0.6f * u * u);
    }

    private static float clamp1(float v, float max) { return Math.max(-max, Math.min(max, v)); }

    /** Per axis: dead zone 0.08, then 0.25u + 0.75u^2 (fine corrections near the centre). */
    private static float flightCurve(float v) {
        float a = Math.abs(v);
        if (a < 0.08f) return 0f;
        float u = (a - 0.08f) / 0.92f;
        return Math.signum(v) * (0.25f * u + 0.75f * u * u);
    }

    // timing
    private final Runnable serviceRun = new Runnable() {
        @Override public void run() {
            serviceQueued = false;
            now = SystemClock.uptimeMillis();
            service();
        }
    };

    /** Everything timed, once per display frame while anything is pending (keys, fingers, waits). */
    private void service() {
        holdTimers();
        hudPointService();
        roseService();
        if (keyboardAt != 0 && now >= keyboardAt) {
            keyboardAt = 0;
            keyboard();
        }
        if (secondTickAt != 0 && now >= secondTickAt) {
            secondTickAt = 0;
            haptic();
        }
        if (mode == MODE_PLAY) {
            aimReconcile();
            pedals(true);                                // before sticks(): heliCollective reads pedalClimb
            sticks();
        } else {
            padPointer();
        }
        if (padLX != 0 || padLY != 0 || padWasd != 0) padLeftStick();
        pumpAll();
        boolean busy = tracks.size() > 0 || keysBusy() || hudBtn != 0 || roseWaitKey != 0 || keyboardAt != 0
                || secondTickAt != 0 || aimWish != zoomed
                || (sit == HELI && mode == MODE_PLAY && heliTilt())    // tilt mode levels with no finger down
                || altHeld || padDeflected(padRX, padRY) || padDeflected(padLX, padLY);
        if (busy && !serviceQueued) {
            serviceQueued = true;
            postOnAnimation(serviceRun);
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        viewAttached = true;
        updateGyroRegistration();
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        windowShown = visibility == View.VISIBLE;
        updateGyroRegistration();
    }

    @Override
    public void onWindowFocusChanged(boolean hasWindowFocus) {
        super.onWindowFocusChanged(hasWindowFocus);
        windowFocused = hasWindowFocus;
        updateGyroRegistration();
        if (!hasWindowFocus) {
            // a system dialog or the shade took the screen: nothing may stay pressed
            now = SystemClock.uptimeMillis();
            releaseAll(true);
            layout();
            invalidate();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(serviceRun);
        serviceQueued = false;
        viewAttached = false;
        updateGyroRegistration();                        // the listener never outlives the view
        dismissPopups();
        super.onDetachedFromWindow();
    }

    private void haptic() {
        if (settings.haptics) performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
    }

    /** A smart action was confirmed (zoom reached, reload started, canopy open, seat changed, boarded). */
    private void doubleTick() {
        haptic();
        secondTickAt = now + 100;
    }

    /** Retries gave up. */
    private void buzz() {
        if (settings.haptics) performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
    }

    // EDIT HUD: what LayoutEditor asks of the pad
    boolean editing() { return editor != null; }

    void editorBack() {
        if (editor != null) editor.back();
        else if (propsMode) propsBack();
    }

    /** GameActivity's Back key. EDIT HUD takes the presses that start while it is open: true for the down and its
     *  lift, which runs editorBack() (sheets first, then a question before discarding). A Back that went down
     *  before the editor opened is not taken, so its ESC still goes up. */
    boolean editorBackKey(int action) {
        if (propsMode && action == KeyEvent.ACTION_DOWN) backToProps = true;
        if (backToProps) {
            if (action == KeyEvent.ACTION_UP) {
                backToProps = false;
                propsBack();
            }
            return true;
        }
        if (!backToEditor && !(editor != null && action == KeyEvent.ACTION_DOWN)) return false;
        if (action == KeyEvent.ACTION_DOWN) {
            backToEditor = true;
        } else if (action == KeyEvent.ACTION_UP) {
            backToEditor = false;
            editorBack();                                // nothing once the editor has closed
        }
        return true;
    }

    /** EDIT HUD: the game keeps running, nothing stays pressed, every touch goes to the editor. */
    void startEditor() {
        if (editor != null || w <= 0 || h <= 0) return;
        now = SystemClock.uptimeMillis();
        releaseAll(true);                                // every key up now; no finger, latch, lock or wish is left
        lastFirePress = 0;                               // no bolt-action re-zoom when the editor closes
        padLX = padLY = padRX = padRY = padClimb = 0;
        tipText = null;
        int live = liveContextCode();
        try {
            editor = new LayoutEditor(this, TouchLayout.load(layoutFile), live);
        } catch (RuntimeException e) {
            // a bug in the editor must not end the game: it stays closed and the log says why
            editor = null;
            GameActivity.log("[touch] layout editor error: " + LayoutEditor.describe(e));
            for (Btn b : all) {
                b.act = A_NONE;
                b.seen = 0;
            }
            poll();
            return;
        }
        GameActivity.log("[touch] layout editor opened in " + TouchLayout.contextKey(live));
        service();
        invalidate();
    }

    /** Closes EDIT HUD. keep: the layout to save, or null when there is nothing to save or it was cancelled.
     *  False when the save failed: the editor stays open and says so. The editor calls this from its touch and
     *  must not touch the pad again once it returned true. */
    boolean stopEditor(TouchLayout keep) {
        if (editor == null) return true;
        if (keep != null) {
            try {
                keep.save(layoutFile);
            } catch (IOException e) {
                GameActivity.log("[touch] layout save failed: " + e.getMessage());
                editor.say("SAVE FAILED: " + e.getMessage());
                return false;
            }
            model = keep;
            GameActivity.log("[touch] layout saved: " + model.summary());
        } else {
            GameActivity.log("[touch] layout editor closed without saving");
        }
        editor = null;
        now = SystemClock.uptimeMillis();
        releaseAll(false);
        buildCustom();
        for (Btn b : all) {                              // nothing from the previews lingers
            b.act = A_NONE;
            b.seen = 0;
        }
        if (chain != null) applyLayout();               // the same context: updateChain would not resolve it again
        poll();                                          // catches up with whatever the game did meanwhile
        return true;
    }

    /** A line at the bottom for a moment, once the editor has closed (DONE with nothing to save). */
    void editorNote(String message) {
        tipText = message;
        tipUntil = SystemClock.uptimeMillis() + 2500;
    }

    /** The context the game is in now (TouchLayout.contextCode): the editor opens on it and marks it NOW. */
    int liveContextCode() {
        int m = !inGame ? MODE_MENU : hudMode > 0 && !isRose(hudMode) ? MODE_HUD : MODE_PLAY;
        return TouchLayout.contextCode(m, hudMode, m == MODE_PLAY ? situation() : 0, pw, cw);
    }

    /** The live context word's role bits (11 commander, 12 squad leader, 13 in a squad), for the preview's words. */
    int liveRoleBits() { return cw & (1 << 11 | 1 << 12 | 1 << 13); }

    /** What a sample's words show: the real layout code run on them, then every field it reads is put back. Only
     *  while editing: the controls keep the preview's acts until stopEditor clears them. logicalLayout reads exactly
     *  these fields besides settings and writes nothing but the controls' fields; a change that makes it read or
     *  write other state must extend the list. */
    TouchLayout.Preview preview(TouchLayout.Sample x, boolean pedals) {
        int oPw = pw, oWw = ww, oSw = sw, oCw = cw, oMap = controlMap, oHud = hudMode, oMode = mode, oSit = sit,
                oLock = lock;
        boolean oQuestion = questionShown, oDrawer = drawerOpen, oRose = roseOverlay, oPedals = pedalMode;
        try {
            pw = x.pw;
            ww = x.ww;
            sw = x.sw;
            cw = x.cw;
            controlMap = x.map;
            hudMode = x.hud;
            mode = x.mode;
            sit = mode == MODE_PLAY ? situation() : 0;
            pedalMode = pedals && TouchLayout.drivable(sit);
            drawerOpen = roseOverlay = false;
            questionShown = mode == MODE_PLAY;           // YES and NO show
            lock = settings.forwardLock ? lockKind() : LOCK_NONE;   // and so does the lock tag
            for (Btn b : all) {
                b.act = A_NONE;
                b.seen = 0;
            }
            logicalLayout();
            int n = 0;
            for (Btn b : base) if (b.id != null) n++;
            TouchLayout.Preview p = new TouchLayout.Preview();
            p.ids = new String[n];
            p.fx = new float[n];
            p.fy = new float[n];
            p.shown = new boolean[n];
            p.labels = new String[n];
            p.fr = new float[n];
            int i = 0;
            for (Btn b : base) {
                if (b.id == null) continue;
                p.ids[i] = b.id;
                p.fx[i] = b.fx;
                p.fy[i] = b.fy;
                p.shown[i] = b.act != A_NONE;
                p.labels[i] = b.label;
                p.fr[i] = b.fr;
                i++;
            }
            for (int cl = 1; cl < p.cellShown.length; cl++) {
                p.cellShown[cl] = cellShown(cl);
                p.cellLabels[cl] = cellLabel(cl);
            }
            p.sit = sit;
            p.stick = stickMode() != SM_NONE;
            return p;
        } finally {
            pw = oPw;
            ww = oWw;
            sw = oSw;
            cw = oCw;
            controlMap = oMap;
            hudMode = oHud;
            mode = oMode;
            sit = oSit;
            lock = oLock;
            questionShown = oQuestion;
            drawerOpen = oDrawer;
            roseOverlay = oRose;
            pedalMode = oPedals;
        }
    }

    /** radius() for the editor: a label's radius fraction at a level's size in percent. */
    float previewRadius(float fr, int sizePct) {
        float r = fr * h * scale;
        return sizePct == 100 ? r : Math.max(0.025f * h, Math.min(0.25f * h, r * (sizePct / 100f)));
    }

    float buttonScale() { return scale; }

    void editorHaptic() { haptic(); }

    // drawing
    private boolean animating;

    private int alpha(int a) { return alphaAt(a, settings.opacity); }

    private static int alphaAt(int a, int opacity) { return Math.max(0, Math.min(255, a * opacity / 100)); }

    @Override
    protected void onDraw(Canvas c) {
        if (editor != null) {                            // also in AUTO after a gamepad was used
            editor.draw(c);
            return;
        }
        if (hidden() && !propsMode) return;
        long t = SystemClock.uptimeMillis();
        animating = false;
        if (mode == MODE_PLAY) {
            drawGhost(c, t);
            drawPadElements(c);
            drawSticks(c);
        }
        for (Btn b : all) if (b.act != A_NONE && !b.off) drawButton(c, b, t);
        if (mode == MODE_PLAY) {
            if (drawerOpen) {
                drawDrawer(c);
            } else {
                if (fanTrack != null) drawFan(c);
                if (chipsTrack != null) drawChips(c);
            }
            if (tipText != null && t < tipUntil) drawTip(c);
        }
        if (propsMode) {
            drawProps(c);
            if (tipText != null && t < tipUntil && mode != MODE_PLAY) drawTip(c);
        }
        if (animating) postInvalidateOnAnimation();
    }

    private void drawButton(Canvas c, Btn b, long t) {
        boolean lit, dim = false, pulse = false, spin = false;
        float progress = -1f;
        switch (b.act) {
            case A_AIM: lit = zoomed; spin = aimWish != zoomed; break;
            case A_RELOAD: lit = bit(ww, 4) || b.fingers > 0; pulse = lowAmmo(); break;
            case A_CROUCH: lit = pose() == 1 || pose() == 2; break;
            case A_DUCK: lit = crouchLatch || b.fingers > 0; break;
            case A_CHUTE: lit = chuteState != 0 || b.fingers > 0; dim = !bit(pw, 6); break;
            case A_EXIT: progress = exitProgress(b); lit = b.fingers > 0; break;
            case A_MORE: lit = drawerOpen; break;
            case A_RCLICK: lit = rclickArmed; break;
            case A_TAG: lit = true; break;
            case A_ROSE: lit = b.fingers > 0 || roseWaitKey == b.key; break;
            case A_CELL: lit = b.fingers > 0 || (b.key == CL_SCORE && scoreLatched); break;
            default: lit = b.fingers > 0; break;
        }
        if (b.latchOwner != 0) lit = true;                 // a latched TOGGLE control stays lit
        // a question waits for an answer (by the control, not the key: the play YES and NO send the same keys)
        Btn o = b.src != null ? b.src : b;
        if ((o == hYes || o == hNo) && bit(cw, 10)) pulse = true;
        int op = b.cfg != null ? settings.opacity * b.cfg.alpha / 100 : settings.opacity;
        boolean boxed = b.cfg != null && b.cfg.shape == SHAPE_RECT;
        float ar = boxed ? RECT_H * b.r : b.r;               // the arcs run on the circle that fits inside
        int k = dim ? 45 : 100;
        fill.setColor(lit ? Color.argb(alphaAt(140 * k / 100, op), 200, 160, 64) : Color.argb(alphaAt(70 * k / 100, op), 20, 20, 20));
        outline(c, b, 1f, fill);
        ring.setColor(Color.argb(alphaAt(160 * k / 100, op), 200, 160, 64));
        outline(c, b, 1f, ring);
        if (pulse) {
            float p = (t % 900) / 900f;
            ring.setColor(Color.argb(alphaAt((int) (200 * (1f - p)), op), 255, 210, 100));
            outline(c, b, 1f + 0.25f * p, ring);
            animating = true;
        }
        if (spin) {
            // the zoom asked for has not arrived yet
            rect.set(b.x - ar * 1.12f, b.y - ar * 1.12f, b.x + ar * 1.12f, b.y + ar * 1.12f);
            ring.setColor(Color.argb(alphaAt(220, op), 255, 210, 100));
            c.drawArc(rect, (t % 1000) * 0.36f, 90f, false, ring);
            animating = true;
        }
        if (progress >= 0) {
            rect.set(b.x - ar * 1.15f, b.y - ar * 1.15f, b.x + ar * 1.15f, b.y + ar * 1.15f);
            ring.setColor(Color.argb(alphaAt(230, op), 255, 210, 100));
            c.drawArc(rect, -90f, 360f * progress, false, ring);
            animating = true;
        }
        // an armed R-CLICK waits for the tap on the map that it turns into a right click there
        labelText(c, b.act == A_RCLICK && rclickArmed ? "TAP MAP" : b.label, b.x, b.y, boxed ? 1.2f * b.r : b.r,
                alphaAt(230 * k / 100, op));
        if (b.act == A_MORE && scoreLatched) {
            fill.setColor(Color.argb(alphaAt(230, op), 255, 210, 100));
            c.drawCircle(b.x + b.r * 0.7f, b.y - b.r * 0.7f, b.r * 0.18f, fill);
        }
    }

    /** The control's outline (circle or rounded rectangle), grown by a factor, drawn with the paint. */
    private void outline(Canvas c, Btn b, float grow, Paint paint) {
        if (b.cfg != null && b.cfg.shape == SHAPE_RECT) {
            float hw = RECT_W * b.r * grow, hh = RECT_H * b.r * grow;
            rect.set(b.x - hw, b.y - hh, b.x + hw, b.y + hh);
            float cr = hh * 0.45f;
            c.drawRoundRect(rect, cr, cr, paint);
        } else {
            c.drawCircle(b.x, b.y, b.r * grow, paint);
        }
    }

    /** How far a point is from the control's centre, relative to its size; at most 1.3 is a hit. */
    private float btnScore(Btn b, float x, float y) {
        float dx = x - b.x, dy = y - b.y;
        if (b.cfg != null && b.cfg.shape == SHAPE_RECT)
            return Math.max(Math.abs(dx) / (RECT_W * b.r), Math.abs(dy) / (RECT_H * b.r));
        return (float) Math.sqrt(dx * dx + dy * dy) / b.r;
    }

    /** A control in the editor's preview, drawn like an unlit control at no less than full opacity; k: percent of
     *  that (45 dimmed, 35 hidden). */
    void drawPreviewButton(Canvas c, float x, float y, float r, String label, int k) {
        int o = Math.max(100, settings.opacity);
        fill.setColor(Color.argb(alphaAt(70 * k / 100, o), 20, 20, 20));
        c.drawCircle(x, y, r, fill);
        ring.setColor(Color.argb(alphaAt(160 * k / 100, o), 200, 160, 64));
        c.drawCircle(x, y, r, ring);
        labelText(c, label, x, y, r, alphaAt(230 * k / 100, o));
    }

    /** RELOAD's ring pulses when the magazine is empty or down to a quarter of the most seen in this slot. */
    private boolean lowAmmo() {
        int r = rounds();
        if (r == 255) return false;
        return r == 0 || (bit(ww, 6) && r * 4 <= maxRounds[slot()]);
    }

    /** How far EXIT's confirm ring has filled for the finger on it, or -1. */
    private float exitProgress(Btn b) {
        for (int i = 0; i < tracks.size(); i++) {
            Track t = tracks.valueAt(i);
            if (t.btn != b || t.kind != T_BUTTON || t.act != A_EXIT || t.stale) continue;
            if (t.done) return 1f;
            long span = Math.max(1, t.holdUntil - t.t0);
            return Math.max(0f, Math.min(1f, (now - t.t0) / (float) span));
        }
        return -1f;
    }

    private void drawLabel(Canvas c, String s, float x, float y, float r, int k) {
        labelText(c, s, x, y, r, alpha(230 * k / 100));
    }

    /** A label inside a disc of radius r, shrunk to fit; a: its alpha. */
    private void labelText(Canvas c, String s, float x, float y, float r, int a) {
        float size = Math.min(0.034f * h, r * 0.55f);
        text.setTextSize(size);
        float width = text.measureText(s);
        if (width > r * 1.7f) {
            size *= r * 1.7f / width;
            text.setTextSize(size);
        }
        text.setColor(Color.argb(a, 255, 230, 160));
        c.drawText(s, x, y + size * 0.35f, text);
    }

    /** A small legend (stick hints, petal captions) at most maxWidth wide. */
    private void drawSmall(Canvas c, String s, float x, float y, float maxWidth, int a) {
        float size = 0.026f * h;
        text.setTextSize(size);
        float width = text.measureText(s);
        if (width > maxWidth) {
            size *= maxWidth / width;
            text.setTextSize(size);
        }
        text.setColor(Color.argb(alpha(a), 255, 230, 160));
        c.drawText(s, x, y + size * 0.35f, text);
    }

    private void drawSticks(Canvas c) {
        Track s = stick;
        if (s != null && stickMode() != SM_NONE && !drawerOpen) {
            float r = stickR();
            fill.setColor(Color.argb(stickAlpha(50), 20, 20, 20));
            c.drawCircle(s.ax, s.ay, r, fill);
            ring.setColor(Color.argb(stickAlpha(160), 200, 160, 64));
            c.drawCircle(s.ax, s.ay, r, ring);
            if (lockKind() != LOCK_NONE && stickAutoLock && settings.forwardLock) {
                ring.setColor(Color.argb(stickAlpha(110), 200, 160, 64));
                c.drawCircle(s.ax, s.ay - 1.4f * r, 0.35f * r, ring);
            }
            knob(c, s, r, 200, 160, 64, 0.4f * stickKnob, stickAlpha(120));
        }
        for (int i = 0; i < tracks.size(); i++) {
            Track t = tracks.valueAt(i);
            if (roseOverlay && t.drag != D_ROSE) continue;
            if (t.drag == D_CAM) {
                float r = AIM_R * h;
                fill.setColor(Color.argb(alpha(40), 20, 20, 20));
                c.drawCircle(t.ax, t.ay, r, fill);
                ring.setColor(Color.argb(alpha(170), 230, 170, 40));
                c.drawCircle(t.ax, t.ay, r, ring);
                knob(c, t, r, 230, 170, 40);
                if (sit == CAR && t.kind == T_ZONE) drawSmall(c, "LOOK", t.ax, t.ay - r - 0.03f * h, r, 160);
            } else if (t.drag == D_FLIGHT) {
                float r = FLIGHT_R * h;
                fill.setColor(Color.argb(alpha(40), 20, 20, 20));
                c.drawCircle(t.ax, t.ay, r, fill);
                ring.setColor(Color.argb(alpha(160), 120, 200, 255));
                c.drawCircle(t.ax, t.ay, r, ring);
                knob(c, t, r, 120, 200, 255);
            } else if (t.drag == D_ROSE) {
                // direction from the press point chooses
                ring.setColor(Color.argb(alpha(90), 255, 230, 160));
                float a = 0.02f * h, b = 0.07f * h;
                for (int k = 0; k < 8; k++) {
                    float cx = (float) Math.cos(k * Math.PI / 4), cy = (float) Math.sin(k * Math.PI / 4);
                    c.drawLine(t.x0 + cx * a, t.y0 + cy * a, t.x0 + cx * b, t.y0 + cy * b, ring);
                }
            }
        }
    }

    private void knob(Canvas c, Track t, float r, int red, int green, int blue) {
        knob(c, t, r, red, green, blue, 0.4f, alpha(120));
    }

    private void knob(Canvas c, Track t, float r, int red, int green, int blue, float cap, int a) {
        float dx = t.x - t.ax, dy = t.y - t.ay;
        float d = (float) Math.sqrt(dx * dx + dy * dy);
        if (d > r) {
            dx = dx * r / d;
            dy = dy * r / d;
        }
        fill.setColor(Color.argb(a, red, green, blue));
        c.drawCircle(t.ax + dx, t.ay + dy, r * cap, fill);
    }

    /** The jet and helicopter always show where the stick is and what it does; the other sticks for 3 s
     *  after the situation changes. */
    private void drawGhost(Canvas c, long t) {
        if (stick != null || roseOverlay || drawerOpen) return;
        int sm = stickMode();
        if (sm == SM_NONE) return;
        // a fixed stick is always on the screen; a floating one is only hinted for a moment
        if (!stickFixed && (!settings.hints || (sit != JET && sit != HELI && t >= ghostUntil))) return;
        float x = stickHomeX * w, y = stickHomeY * h, r = stickR(), m = 0.03f * h;
        float fade = stickFixed ? 2f : 1f;
        fill.setColor(Color.argb(stickAlpha((int) (25 * fade)), 20, 20, 20));
        c.drawCircle(x, y, r, fill);
        ring.setColor(Color.argb(stickAlpha((int) (70 * fade)), 200, 160, 64));
        c.drawCircle(x, y, r, ring);
        fill.setColor(Color.argb(stickAlpha((int) (45 * fade)), 200, 160, 64));
        c.drawCircle(x, y, r * 0.4f * stickKnob, fill);
        if (!settings.hints) return;
        if (sm == SM_JET || sm == SM_HELI) {
            if (!pedalMode) {                            // with pedals THR+ / THR- (UP / DOWN) are buttons
                drawSmall(c, sm == SM_JET ? "THR+" : "UP", x, y - r - m, r, 150);
                drawSmall(c, sm == SM_JET ? "THR-" : "DOWN", x, y + r + m, r, 150);
            }
            drawSmall(c, "YAW", x - r - 1.6f * m, y, r, 150);
            drawSmall(c, "YAW", x + r + 1.6f * m, y, r, 150);
        } else {
            String drive = pedalMode ? "STEER" : "DRIVE";
            drawSmall(c, sm == SM_GLIDE ? "GLIDE" : sm == SM_CLIMB ? "CLIMB" : sm == SM_DRIVE ? drive : "MOVE",
                    x, y, r * 0.75f, 150);
        }
    }

    private void drawDrawer(Canvas c) {
        rect.set(0.045f * w, 0.185f * h, 0.435f * w, 0.925f * h);
        fill.setColor(Color.argb(alpha(170), 10, 12, 10));
        c.drawRoundRect(rect, 0.03f * h, 0.03f * h, fill);
        float hw = 0.033f * w, hh = 0.05f * h;
        int current = slot(), own = seat();
        for (int row = 0; row < CELL_Y.length; row++) {
            for (int col = 0; col < CELL_X.length; col++) {
                int id = cell(col, row);
                if (id == 0) continue;
                float x = CELL_X[col] * w, y = CELL_Y[row] * h;
                String label, caption = null;
                boolean lit = false, dim = false;
                if (id > CL_SLOT && id <= CL_SLOT + 8) {
                    int s = id - CL_SLOT;
                    label = s == current ? "MODE" : DIGITS[s];
                    caption = SLOT_NAMES[s];
                } else if (id >= CL_SEAT && id < CL_SEAT + 8) {
                    int i = id - CL_SEAT;
                    label = SEAT_LABELS[i];
                    lit = i == own;
                    dim = !lit && bit(sw, 8 + i);
                } else {
                    label = id == CL_CMDR && !bit(cw, 11) ? "SQUADS" : CELL_LABELS[id];
                    lit = (id == CL_SCORE && scoreLatched) || (id == CL_GYRO && gyroEnabled);
                }
                int k = dim ? 45 : 100;
                rect.set(x - hw, y - hh, x + hw, y + hh);
                fill.setColor(lit ? Color.argb(alpha(150 * k / 100), 200, 160, 64) : Color.argb(alpha(90 * k / 100), 30, 30, 30));
                c.drawRoundRect(rect, hh, hh, fill);
                ring.setColor(Color.argb(alpha(150 * k / 100), 200, 160, 64));
                c.drawRoundRect(rect, hh, hh, ring);
                if (caption == null) {
                    drawSmall(c, label, x, y, hw * 1.7f, 230 * k / 100);
                } else {
                    drawSmall(c, label, x, y - 0.015f * h, hw * 1.7f, 230 * k / 100);
                    drawSmall(c, caption, x, y + 0.022f * h, hw * 1.6f, 160 * k / 100);
                }
            }
        }
    }

    private void drawFan(Canvas c) {
        Track f = fanTrack;
        int current = slot();
        float r = 0.05f * h, hit = r * 1.3f;
        for (int s = 1; s <= 8; s++) {
            if (!bit(cw, s)) continue;
            float x = petalX(s), y = petalY(s);
            float dx = f.x - x, dy = f.y - y;
            boolean over = dx * dx + dy * dy <= hit * hit;
            fill.setColor(over ? Color.argb(alpha(160), 200, 160, 64) : Color.argb(alpha(110), 20, 20, 20));
            c.drawCircle(x, y, r, fill);
            ring.setColor(Color.argb(alpha(170), 200, 160, 64));
            c.drawCircle(x, y, r, ring);
            drawLabel(c, s == current ? "MODE" : DIGITS[s], x, y, r, 100);
            drawSmall(c, SLOT_NAMES[s], x, y + r + 0.02f * h, 0.06f * w, 200);
        }
    }

    private void drawChips(Canvas c) {
        Track f = chipsTrack;
        int own = seat();
        float r = 0.045f * h, hit = r * 1.3f, y = chipY();
        for (int i = 0; i < 8; i++) {
            if (!bit(sw, i)) continue;
            float x = chipX(i);
            float dx = f.x - x, dy = f.y - y;
            boolean over = dx * dx + dy * dy <= hit * hit && free(i);
            int k = bit(sw, 8 + i) && i != own ? 45 : 100;            // taken seats are dimmed
            fill.setColor(over ? Color.argb(alpha(160), 200, 160, 64) : Color.argb(alpha(110 * k / 100), 20, 20, 20));
            c.drawCircle(x, y, r, fill);
            ring.setColor(Color.argb(alpha(170 * k / 100), 200, 160, 64));
            c.drawCircle(x, y, r, ring);
            if (i == own) c.drawCircle(x, y, r * 1.18f, ring);        // our own seat is ringed
            drawLabel(c, DIGITS[i + 1], x, y, r, k);
        }
    }

    private void drawTip(Canvas c) {
        float size = 0.03f * h, max = 0.5f * w;
        text.setTextSize(size);
        float width = text.measureText(tipText);
        if (width > max) {
            size *= max / width;
            text.setTextSize(size);
            width = max;
        }
        float x = 0.5f * w, y = 0.955f * h;
        rect.set(x - width / 2 - 0.02f * h, y - size, x + width / 2 + 0.02f * h, y + size * 0.6f);
        fill.setColor(Color.argb(alpha(170), 10, 12, 10));
        c.drawRoundRect(rect, size * 0.5f, size * 0.5f, fill);
        text.setColor(Color.argb(alpha(240), 255, 230, 160));
        c.drawText(tipText, x, y + size * 0.3f, text);
    }


    // ================================================================================================
    // Saved settings: per-button config, duplicates, gyroscope
    // ================================================================================================

    private void loadHudConfig() {
        gyroEnabled = prefs.getBoolean("gyro.enabled", false);
        gyroMode = Math.max(GYRO_ALWAYS, Math.min(GYRO_FIRE, prefs.getInt("gyro.mode", GYRO_ALWAYS)));
        gyroSensitivityX = Math.max(0.1f, Math.min(GYRO_SENS_MAX, prefs.getFloat("gyro.sx", 1f)));
        gyroSensitivityY = Math.max(0.1f, Math.min(GYRO_SENS_MAX, prefs.getFloat("gyro.sy", 1f)));
        gyroInvertY = prefs.getBoolean("gyro.invy", false);
        stickFixed = prefs.getBoolean("stick.fixed", false);
        stickRadius = Math.max(0.5f, Math.min(1.6f, prefs.getFloat("stick.radius", 1f)));
        stickKnob = Math.max(0.5f, Math.min(1.5f, prefs.getFloat("stick.knob", 1f)));
        stickAlphaPct = Math.max(10, Math.min(100, prefs.getInt("stick.alpha", 100)));
        stickDeadPct = Math.max(0, Math.min(50, prefs.getInt("stick.dead", 0)));
        stickInstant = prefs.getBoolean("stick.instant", true);
        stickSprintPct = Math.max(70, Math.min(100, prefs.getInt("stick.sprint", 95)));
        stickCircleOnly = prefs.getBoolean("stick.circle", false);
        stickHomeX = Math.max(0.05f, Math.min(0.45f, prefs.getFloat("stick.hx", 0.17f)));
        stickHomeY = Math.max(0.40f, Math.min(0.95f, prefs.getFloat("stick.hy", 0.70f)));
        stickAutoSprint = prefs.getBoolean("stick.autosprint", false);
        stickAutoLock = prefs.getBoolean("stick.autolock", false);
        dpadOn = prefs.getBoolean("dpad.on", false);
        dpadShared = prefs.getBoolean("dpad.shared", true);
        dpadFloat = prefs.getBoolean("dpad.float", false);
        dpadHomeX = Math.max(0.05f, Math.min(0.45f, prefs.getFloat("dpad.hx", 0.17f)));
        dpadHomeY = Math.max(0.40f, Math.min(0.95f, prefs.getFloat("dpad.hy", 0.70f)));
        dpadRadius = Math.max(0.5f, Math.min(1.6f, prefs.getFloat("dpad.radius", 1f)));
        dpadAlphaPct = Math.max(10, Math.min(100, prefs.getInt("dpad.alpha", 100)));
        dpadDeadPct = Math.max(0, Math.min(60, prefs.getInt("dpad.dead", 0)));
        dpadDiagDeg = Math.max(20, Math.min(70, prefs.getInt("dpad.diag", 45)));
        rlsOn = prefs.getBoolean("rls.on", false);
        rlsHomeX = Math.max(0.55f, Math.min(0.95f, prefs.getFloat("rls.hx", 0.83f)));
        rlsHomeY = Math.max(0.25f, Math.min(0.95f, prefs.getFloat("rls.hy", 0.62f)));
        rlsRadius = Math.max(0.5f, Math.min(1.6f, prefs.getFloat("rls.radius", 1f)));
        rlsAlphaPct = Math.max(10, Math.min(100, prefs.getInt("rls.alpha", 100)));
        rlsDeadPct = Math.max(0, Math.min(40, prefs.getInt("rls.dead", 8)));
        rlsSensX = Math.max(1f, Math.min(RLS_SENS_MAX, prefs.getFloat("rls.sx", 4f)));
        rlsSensY = Math.max(1f, Math.min(RLS_SENS_MAX, prefs.getFloat("rls.sy", 4f)));
        if (!prefs.getBoolean("input.v2", false)) {      // the new defaults: no dead zone on the stick and the D-pad
            stickDeadPct = 0;
            dpadDeadPct = 0;
            prefs.edit().putInt("stick.dead", 0).putInt("dpad.dead", 0).putBoolean("input.v2", true).apply();
        }
        maxVehicleSwipeDelta = Math.max(VEH_CAP_MIN, Math.min(VEH_CAP_MAX, prefs.getFloat("swipe.cap", TICK_LAND)));
        for (int i = 0; i < SWIPE_SLOTS; i++) {
            swipeSensX[i] = Math.max(0.1f, Math.min(SWIPE_SENS_MAX, prefs.getFloat("swipe.x." + i, 1f)));
            swipeSensY[i] = Math.max(0.1f, Math.min(SWIPE_SENS_MAX, prefs.getFloat("swipe.y." + i, 1f)));
        }
        String json = prefs.getString(PREF_HUD, null);
        if (json == null) return;
        try {
            JSONObject root = new JSONObject(json);
            nextUid = Math.max(1, root.optInt("next", 1));
            JSONObject c = root.optJSONObject("cfg");
            if (c != null) {
                Iterator<String> it = c.keys();
                while (it.hasNext()) {
                    String k = it.next();
                    JSONObject o = c.optJSONObject(k);
                    if (o != null) cfgs.put(k, BtnCfg.from(o));
                }
            }
            JSONArray us = root.optJSONArray("users");
            if (us != null) {
                for (int i = 0; i < us.length(); i++) {
                    JSONObject o = us.optJSONObject(i);
                    if (o == null) continue;
                    UserCopy u = new UserCopy();
                    u.uid = o.optString("uid", "");
                    u.src = o.optString("src", "");
                    u.x = Math.max(0.03f, Math.min(0.97f, (float) o.optDouble("x", 0.5)));
                    u.y = Math.max(0.05f, Math.min(0.95f, (float) o.optDouble("y", 0.5)));
                    if (u.uid.length() > 0 && u.src.length() > 0) userCopies.add(u);
                }
            }
        } catch (JSONException e) {
            GameActivity.log("[touch] button settings unreadable: " + e.getMessage());
        }
    }

    /** The MAP button (key M) is a control of its own; it is added once, at the top left of the minimap. After that
     *  it is the player's: moved, resized, made see-through or deleted in EDIT HUD+. */
    private void ensureMapButton() {
        if (prefs.getBoolean("hud.mapInit", false)) return;
        UserCopy u = new UserCopy();
        u.uid = "u" + nextUid++;
        u.src = MAP_SRC;
        u.x = 0.66f;
        u.y = 0.085f;
        userCopies.add(u);
        cfgs.put(u.uid, new BtnCfg());
        saveHudConfig();
        prefs.edit().putBoolean("hud.mapInit", true).apply();
    }

    private static int fKeyIndex(String src) {
        if (src == null || src.length() != 3 || !src.startsWith("@f")) return -1;
        char d = src.charAt(2);
        return d >= '1' && d <= '5' ? d - '1' : -1;
    }

    /** The five seat buttons F1-F5 are added once, as a compact row at the top; any of them can be deleted. */
    private void ensureFKeys() {
        if (prefs.getBoolean("hud.fInit", false)) return;
        addMissingFKeys();
        prefs.edit().putBoolean("hud.fInit", true).apply();
    }

    private void addMissingFKeys() {
        for (int i = 0; i < 5; i++) {
            String src = "@f" + (i + 1);
            boolean have = false;
            for (UserCopy c : userCopies) if (src.equals(c.src)) have = true;
            if (have) continue;
            UserCopy u = new UserCopy();
            u.uid = "u" + nextUid++;
            u.src = src;
            u.x = 0.45f + 0.04f * i;
            u.y = 0.085f;
            userCopies.add(u);
            cfgs.put(u.uid, new BtnCfg());
        }
        saveHudConfig();
    }

    private void saveHudConfig() {
        try {
            JSONObject root = new JSONObject();
            root.put("v", 1);
            root.put("next", nextUid);
            JSONObject c = new JSONObject();
            for (String k : cfgs.keySet()) {
                BtnCfg v = cfgs.get(k);
                if (v != null && !v.plain()) c.put(k, v.json());
            }
            root.put("cfg", c);
            JSONArray us = new JSONArray();
            for (UserCopy u : userCopies) {
                JSONObject o = new JSONObject();
                o.put("uid", u.uid);
                o.put("src", u.src);
                o.put("x", (double) u.x);
                o.put("y", (double) u.y);
                us.put(o);
            }
            root.put("users", us);
            prefs.edit().putString(PREF_HUD, root.toString()).apply();
        } catch (JSONException e) {
            GameActivity.log("[touch] button settings not saved: " + e.getMessage());
        }
    }

    private void saveGyro() {
        prefs.edit().putBoolean("gyro.enabled", gyroEnabled).putInt("gyro.mode", gyroMode)
                .putFloat("gyro.sx", gyroSensitivityX).putFloat("gyro.sy", gyroSensitivityY)
                .putBoolean("gyro.invy", gyroInvertY).apply();
    }

    private static String cfgKey(Btn b) { return b.id != null ? b.id : b.uid; }

    private BtnCfg cfgFor(Btn b) {
        String k = cfgKey(b);
        BtnCfg c = k == null ? null : cfgs.get(k);
        if (c == null) {
            c = new BtnCfg();
            if (k != null) cfgs.put(k, c);
        }
        b.cfg = c;
        return c;
    }

    private void bindCfgs() {
        for (Btn b : all) {
            String k = cfgKey(b);
            b.cfg = k == null ? null : cfgs.get(k);
        }
    }

    private static String bindName(int code) {
        if (code == 0) return "AUTO";
        for (int i = 0; i < BIND_CODES.length; i++) if (BIND_CODES[i] == code) return BIND_NAMES[i];
        return "KEY " + code;
    }

    /** The next (dir 1) or previous (-1) key in the list; 0 (AUTO / NONE) sits before the first and after the last. */
    private static int cycleBind(int code, int dir) {
        int idx = -1;
        for (int i = 0; i < BIND_CODES.length; i++) if (BIND_CODES[i] == code) idx = i;
        idx += dir;
        if (idx < -1) idx = BIND_CODES.length - 1;
        else if (idx >= BIND_CODES.length) idx = -1;
        return idx < 0 ? 0 : BIND_CODES[idx];
    }

    // ================================================================================================
    // TOGGLE: one press holds the keys, the next one lets them go
    // ================================================================================================

    private static boolean toggleable(int act) {
        return act == A_TAP || act == A_HOLD || act == A_FIRE || act == A_LFIRE || act == A_RMB || act == A_LALT
                || act == A_JUMP;
    }

    private boolean toggleOn(Btn b) {
        return b.cfg != null && b.cfg.trigger == TRIG_TOGGLE && mode != MODE_MENU && toggleable(b.act);
    }

    private int[] toggleKeys(Btn b) {
        int first;
        switch (b.act) {
            case A_FIRE: case A_LFIRE: first = LMB; break;
            case A_RMB: case A_LALT: first = RMB; break;
            case A_JUMP: first = SPACE; break;
            default: first = b.key; break;
        }
        int second = b.cfg != null ? b.cfg.key2 : 0;
        if (second != 0 && second != first) return new int[] {first, second};
        return new int[] {first};
    }

    private long allocLatch() {
        for (int bit = LATCH_FIRST; bit <= LATCH_LAST; bit++) {
            long own = 1L << bit;
            if ((latchUsed & own) == 0) {
                latchUsed |= own;
                return own;
            }
        }
        return OWN_LATCH_SHARED;
    }

    /** The finger's keys stay down after its lift: they move to the control's own latch owner. */
    private void latch(Btn b) {
        int[] codes = toggleKeys(b);
        long own = allocLatch();
        b.latchOwner = own;
        b.latchKeys = codes;
        for (int code : codes) if (code != 0) hold(code, own, 0);
    }

    private void unlatch(Btn b) {
        long own = b.latchOwner;
        int[] codes = b.latchKeys;
        b.latchOwner = 0;
        b.latchKeys = null;
        if (own == 0) return;
        if (own != OWN_LATCH_SHARED) latchUsed &= ~own;
        if (codes != null) for (int code : codes) if (code != 0) release(code, own);
    }

    private void clearLatches() {
        for (Btn b : all) if (b.latchOwner != 0) unlatch(b);
        latchUsed = 0;
    }

    // ================================================================================================
    // Gyroscope
    // ================================================================================================

    boolean gyroAvailable() { return gyroSensor != null; }

    void setGyroEnabled(boolean on) {
        gyroEnabled = on;
        gyroRestX = gyroRestY = 0f;
        updateGyroRegistration();
        saveGyro();
    }

    void setGyroMode(int m) {
        gyroMode = Math.max(GYRO_ALWAYS, Math.min(GYRO_FIRE, m));
        saveGyro();
    }

    void setGyroSensitivity(float x, float y) {
        gyroSensitivityX = Math.max(0.1f, Math.min(GYRO_SENS_MAX, x));
        gyroSensitivityY = Math.max(0.1f, Math.min(GYRO_SENS_MAX, y));
        saveGyro();
    }

    void setGyroInvertY(boolean on) {
        gyroInvertY = on;
        saveGyro();
    }

    /** GameActivity.onPause(): the gyroscope listener goes (no battery use, no leak while the app is away). */
    public void pauseSensors() {
        sensorsPaused = true;
        updateGyroRegistration();
    }

    /** GameActivity.onResume(). */
    public void resumeSensors() {
        sensorsPaused = false;
        updateGyroRegistration();
    }

    /** The listener is registered only while the gyroscope is on, the view is attached, shown and has the window
     *  focus, and the activity is not paused; every other moment it is unregistered. */
    private void updateGyroRegistration() {
        boolean want = gyroEnabled && gyroSensor != null && sensorManager != null && viewAttached && windowFocused
                && windowShown && !sensorsPaused;
        if (want == gyroRegistered) return;
        if (want) {
            gyroLastTs = 0;
            gyroRestX = gyroRestY = 0f;
            gyroRegistered = sensorManager.registerListener(gyroListener, gyroSensor, SensorManager.SENSOR_DELAY_GAME);
        } else {
            sensorManager.unregisterListener(gyroListener);
            gyroRegistered = false;
        }
    }

    private int currentRotation() {
        Display d = getDisplay();
        if (d == null) {
            WindowManager wm = (WindowManager) getContext().getSystemService(Context.WINDOW_SERVICE);
            if (wm != null) d = wm.getDefaultDisplay();
        }
        return d != null ? d.getRotation() : Surface.ROTATION_90;
    }

    private int gyroRotation() {
        long t = SystemClock.uptimeMillis();
        if (t - rotationAt > 250) {
            rotationAt = t;
            displayRotation = currentRotation();
        }
        return displayRotation;
    }

    private static float gyroDead(float v) {
        float a = Math.abs(v);
        return a < GYRO_DEAD ? 0f : Math.signum(v) * (a - GYRO_DEAD);
    }

    private boolean gyroHeld(int a1, int a2) {
        for (int i = 0; i < tracks.size(); i++) {
            Track t = tracks.valueAt(i);
            if (t.kind == T_BUTTON && !t.stale && (t.act == a1 || t.act == a2)) return true;
        }
        return false;
    }

    /** Whether the gyroscope may move the view now: the mode (always / only AIM / only FIRE) and the game state. */
    private boolean gyroActive() {
        if (!gyroEnabled || editor != null || propsMode || !inGame || mode != MODE_PLAY || roseOverlay || drawerOpen
                || scoreLatched) return false;
        switch (gyroMode) {
            case GYRO_AIM: return zoomed || aimWish || gyroHeld(A_AIM, A_AIM);
            case GYRO_FIRE: return isDown(LMB) || gyroHeld(A_FIRE, A_LFIRE);
            default: return true;
        }
    }

    /** One gyroscope sample (rad/s about the device's x, y, z). The rates are turned to the screen's axes first, so
     *  a phone held in landscape either way turns the view the same way, then they go to the same look() as a
     *  finger's drag. */
    private void gyroEvent(SensorEvent ev) {
        if (ev.values == null || ev.values.length < 3) return;
        long ts = ev.timestamp;
        float dt = gyroLastTs == 0 ? 0f : (ts - gyroLastTs) * 1e-9f;
        gyroLastTs = ts;
        if (dt <= 0f || dt > 0.1f) return;                   // the first sample, or a gap (the sensor was off)
        if (!gyroActive()) {
            gyroRestX = gyroRestY = 0f;
            gyroPendX = gyroPendY = 0f;
            return;
        }
        float vx = ev.values[0], vy = ev.values[1];
        float rx, ry;       // angular rate about the screen's right axis (pitch) and its up axis (yaw)
        switch (gyroRotation()) {
            case Surface.ROTATION_90:  rx = -vy; ry = vx; break;
            case Surface.ROTATION_180: rx = -vx; ry = -vy; break;
            case Surface.ROTATION_270: rx = vy; ry = -vx; break;
            default: rx = vx; ry = vy; break;
        }
        rx = gyroDead(rx);
        ry = gyroDead(ry);
        if (rx == 0f && ry == 0f) return;
        float k = GYRO_RAD_TO_DEG * GYRO_COUNTS_PER_DEG * dt;
        if (bit(ww, 2)) k = k * settings.zoomLook / 100f;     // a zoomed weapon turns slower, as a drag does
        // turning the phone right (clockwise from above) is a negative rate about the up axis; pitching its top
        // edge up is a positive rate about the right axis and moves the mouse up (negative y)
        gyroRestX += -ry * k * gyroSensitivityX;
        gyroRestY += -rx * k * gyroSensitivityY * (gyroInvertY ? -1f : 1f);
        int sx = (int) gyroRestX, sy = (int) gyroRestY;       // whole counts; the rest waits for the next sample
        gyroRestX -= sx;
        gyroRestY -= sy;
        if (groundVehicleSit()) {
            gyroPendX += sx;                             // a turret: sticks() sends this frame's part, cut to the limit
            gyroPendY += sy;
        } else {
            look(sx, sy);
        }
    }

    // ================================================================================================
    // EDIT HUD+: the live controls, tap one to edit it
    // ================================================================================================

    private static final String[] BAR_LABELS = {"LAYOUT", "GYRO", "SWIPE", "ADD", "DONE"};

    private float barX(int i) { return (0.14f + 0.105f * i) * w; }

    private float barY() { return 0.93f * h; }

    private int barAt(float x, float y) {
        for (int i = 0; i < BAR_LABELS.length; i++)
            if (Math.abs(x - barX(i)) <= 0.05f * w && Math.abs(y - barY()) <= 0.055f * h) return i;
        return -1;
    }

    /** EDIT HUD (MORE): every control on the screen can be tapped for its properties; LAYOUT opens the old editor
     *  (places, sizes and levels per situation), GYRO the gyroscope panel. */
    void startPropsMode() {
        if (propsMode || editor != null || w <= 0 || h <= 0) return;
        now = SystemClock.uptimeMillis();
        releaseAll(true);                                // nothing stays pressed, no finger, latch or lock is left
        lastFirePress = 0;
        padLX = padLY = padRX = padRY = padClimb = 0;
        peripheralAt = 0;
        propsMode = true;
        propsSel = null;
        propsPointer = -1;
        propsBarHit = -1;
        propsDown = null;
        padNote("TAP A CONTROL TO EDIT IT");
        service();
        invalidate();
    }

    private void stopPropsMode() {
        if (!propsMode) return;
        dismissPopups();
        saveHudConfig();
        propsMode = false;
        propsSel = null;
        propsPointer = -1;
        propsBarHit = -1;
        propsDown = null;
        propsDragging = false;
        now = SystemClock.uptimeMillis();
        releaseAll(false);
        layout();
        poll();
        invalidate();
    }

    private void propsBack() {
        if (propsPopup != null || gyroPopup != null || swipePopup != null) {
            dismissPopups();
            propsSel = null;
            propsElem = -1;
            invalidate();
        } else {
            stopPropsMode();
        }
    }

    private void padNote(String message) {
        tipText = message;
        tipUntil = SystemClock.uptimeMillis() + 2500;
        invalidate();
    }

    private Btn propsHit(float x, float y) {
        Btn best = null;
        float bestScore = 1.3f;
        for (Btn b : all) {
            if (b.act == A_NONE || b.tierHide || b.r <= 0) continue;
            float score = btnScore(b, x, y);
            if (score <= bestScore) {
                best = b;
                bestScore = score;
            }
        }
        return best;
    }

    private UserCopy userCopyOf(String uid) {
        for (UserCopy u : userCopies) if (u.uid.equals(uid)) return u;
        return null;
    }

    private boolean propsTouch(MotionEvent e) {
        now = SystemClock.uptimeMillis();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                propsPointer = e.getPointerId(0);
                float x = e.getX(), y = e.getY();
                propsBarHit = barAt(x, y);
                propsDown = null;
                propsDragging = false;
                propsElemDown = -1;
                if (propsBarHit < 0) {
                    Btn b = propsHit(x, y);
                    if (b != null) {
                        propsDown = b;
                        propsPx = x;
                        propsPy = y;
                        propsSel = b;
                        propsElem = -1;
                        haptic();
                        showPropsPanel(b);
                    } else {
                        int[] hits = elemHits(x, y);
                        if (hits.length > 0) {
                            // the left stick, D-pad and right look stick may lie on each other: the selected one
                            // is dragged and a tap on the same spot goes on to the layer below it
                            propsPx = x;
                            propsPy = y;
                            propsSel = null;
                            int pick = hits[0];
                            propsElemCycle = false;
                            for (int e2 : hits) {
                                if (e2 == propsElem && propsPopup != null) {
                                    pick = e2;
                                    propsElemCycle = hits.length > 1;
                                }
                            }
                            propsElem = pick;
                            propsElemDown = pick;
                            haptic();
                            showElemPanel(pick);
                        } else {
                            dismissProps();                  // a tap on nothing closes the panel
                            propsSel = null;
                            propsElem = -1;
                        }
                    }
                }
                break;
            }
            case MotionEvent.ACTION_MOVE: {
                int i = e.findPointerIndex(propsPointer);
                if (i >= 0 && propsElemDown >= 0) {
                    float x = e.getX(i), y = e.getY(i);
                    if (!propsDragging && Math.hypot(x - propsPx, y - propsPy) > 0.025f * h) {
                        propsDragging = true;
                        propsElemCycle = false;
                        dismissProps();
                    }
                    if (propsDragging) setElemPos(propsElemDown, x / w, y / h);
                    break;
                }
                if (i < 0 || propsDown == null || propsDown.uid == null) break;   // only duplicates move here
                float x = e.getX(i), y = e.getY(i);
                if (!propsDragging && Math.hypot(x - propsPx, y - propsPy) > 0.025f * h) {
                    propsDragging = true;
                    dismissProps();
                }
                if (propsDragging) {
                    propsDown.px = Math.max(0.03f, Math.min(0.97f, x / w));
                    propsDown.py = Math.max(0.05f, Math.min(0.95f, y / h));
                    UserCopy u = userCopyOf(propsDown.uid);
                    if (u != null) {
                        u.x = propsDown.px;
                        u.y = propsDown.py;
                    }
                    placeOne(propsDown);
                }
                break;
            }
            case MotionEvent.ACTION_UP: {
                int i = e.findPointerIndex(propsPointer);
                float x = i >= 0 ? e.getX(i) : e.getX(), y = i >= 0 ? e.getY(i) : e.getY();
                int bar = propsBarHit;
                Btn moved = propsDragging ? propsDown : null;
                if (propsElemDown >= 0) {
                    int el = propsElemDown;
                    propsElemDown = -1;
                    if (propsDragging) {
                        saveStick();
                        saveElements();
                        showElemPanel(el);
                    } else if (propsElemCycle) {
                        int[] hits = elemHits(propsPx, propsPy);
                        for (int k = 0; k < hits.length; k++) {
                            if (hits[k] == el) {
                                propsElem = hits[(k + 1) % hits.length];
                                showElemPanel(propsElem);
                                break;
                            }
                        }
                    }
                    propsElemCycle = false;
                    propsDragging = false;
                    propsPointer = -1;
                    break;
                }
                propsBarHit = -1;
                propsDown = null;
                propsDragging = false;
                propsPointer = -1;
                if (bar >= 0) {
                    if (barAt(x, y) == bar) propsBarAction(bar);
                } else if (moved != null) {
                    saveHudConfig();
                    showPropsPanel(moved);
                }
                break;
            }
            case MotionEvent.ACTION_CANCEL:
                propsElemDown = -1;
                propsBarHit = -1;
                propsDown = null;
                propsDragging = false;
                propsPointer = -1;
                break;
            default:
                break;
        }
        invalidate();
        return true;
    }

    private void propsBarAction(int bar) {
        haptic();
        switch (bar) {
            case 0:
                stopPropsMode();
                post(this::startEditor);
                break;
            case 1:
                toggleGyroPanel();
                break;
            case 2:
                toggleSwipePanel();
                break;
            case 3:
                showElementsPanel();
                break;
            default:
                stopPropsMode();
                break;
        }
    }

    private void drawProps(Canvas c) {
        float stroke = ring.getStrokeWidth();
        for (Btn b : all) {
            if (b.act == A_NONE || b.r <= 0 || b.tierHide) continue;
            boolean sel = b == propsSel;
            if (b.off) {                                  // hidden by the player: a ghost, so it can be brought back
                fill.setColor(Color.argb(70, 20, 20, 20));
                outline(c, b, 1f, fill);
                labelText(c, b.label, b.x, b.y, b.r, 110);
            }
            ring.setColor(sel ? Color.argb(255, 255, 255, 255) : Color.argb(170, 110, 190, 255));
            ring.setStrokeWidth(sel ? stroke * 2.2f : stroke);
            outline(c, b, 1.14f, ring);
        }
        ring.setStrokeWidth(stroke);
        for (int e = 0; e < 3; e++) {                  // the stick and the pads: tap one, drag it to move it
            if (!elemOn(e)) continue;
            boolean sel = (propsElem == e && propsPopup != null) || propsElemDown == e;
            float cx = elemX(e) * w, cy = elemY(e) * h, r = elemR(e);
            fill.setColor(Color.argb(50, 20, 20, 20));
            c.drawCircle(cx, cy, r, fill);
            ring.setColor(sel ? Color.argb(255, 255, 255, 255)
                    : e == E_DPAD ? Color.argb(190, 120, 230, 140) : e == E_RLS ? Color.argb(190, 255, 170, 70)
                    : Color.argb(170, 110, 190, 255));
            ring.setStrokeWidth(sel ? stroke * 2.2f : stroke);
            c.drawCircle(cx, cy, r, ring);
            ring.setStrokeWidth(stroke);
            String name = e == E_DPAD ? "D-PAD" : e == E_RLS ? "R-LOOK" : stickFixed ? "STICK FIXED" : "STICK FLOAT";
            labelText(c, name, cx, cy + (e == E_DPAD ? 0.35f : e == E_RLS ? 0f : -0.35f) * r, r * 0.8f, 230);
        }
        float hw = 0.05f * w, hh = 0.055f * h;
        for (int i = 0; i < BAR_LABELS.length; i++) {
            float x = barX(i), y = barY();
            rect.set(x - hw, y - hh, x + hw, y + hh);
            boolean lit = propsBarHit == i || (i == 1 && gyroEnabled);
            fill.setColor(lit ? Color.argb(235, 200, 160, 64) : Color.argb(225, 20, 22, 16));
            c.drawRoundRect(rect, hh, hh, fill);
            ring.setColor(Color.argb(240, 200, 160, 64));
            c.drawRoundRect(rect, hh, hh, ring);
            labelText(c, BAR_LABELS[i], x, y, hw * 0.9f, lit ? 255 : 235);
        }
        labelText(c, "EDIT HUD: TAP A CONTROL OR RING", barX(2), barY() - 1.75f * hh, 0.22f * w, 230);
    }

    /** Adds, removes or changes controls: the lists are built again from the saved levels and the duplicates. */
    private void rebuildButtons(String reselectKey) {
        clearLatches();
        buildCustom();
        for (Btn b : all) {
            b.act = A_NONE;
            b.seen = 0;
        }
        if (chain != null) applyLayout();
        layout();
        propsSel = null;
        if (reselectKey != null) {
            for (Btn b : all) {
                if (reselectKey.equals(cfgKey(b))) {
                    propsSel = b;
                    break;
                }
            }
        }
        invalidate();
    }

    private void duplicateButton(Btn b) {
        Btn root = b.src != null ? b.src : b;
        String srcId = root.id != null ? root.id : (b.src == null ? b.userSrc : null);
        if (srcId == null) {
            padNote("THIS CONTROL CAN'T BE DUPLICATED");
            return;
        }
        UserCopy u = new UserCopy();
        u.uid = "u" + nextUid++;
        u.src = srcId;
        float nx = b.px + 2.4f * b.r / w;
        if (nx > 0.93f) nx = b.px - 2.4f * b.r / w;
        u.x = Math.max(0.05f, Math.min(0.95f, nx));
        u.y = b.py;
        BtnCfg copy = b.cfg != null ? b.cfg.copy() : new BtnCfg();
        cfgs.put(u.uid, copy);
        userCopies.add(u);
        saveHudConfig();
        dismissProps();
        rebuildButtons(u.uid);
        if (propsSel != null) showPropsPanel(propsSel);
        padNote("DUPLICATED: DRAG THE COPY TO MOVE IT");
    }

    private void deleteButton(Btn b) {
        Btn root = b.src != null ? b.src : b;
        if (b.uid != null) {
            UserCopy u = userCopyOf(b.uid);
            if (u != null) userCopies.remove(u);
            cfgs.remove(b.uid);
            saveHudConfig();
            dismissProps();
            rebuildButtons(null);
            padNote("DELETED");
            return;
        }
        if (root == bMore) {
            padNote("MORE CAN'T BE HIDDEN");
            return;
        }
        BtnCfg c = cfgFor(b);
        c.hidden = !c.hidden;
        saveHudConfig();
        propsRelayout();
        showPropsPanel(b);
        padNote(c.hidden ? "HIDDEN: TAP IT AGAIN TO SHOW IT" : "SHOWN");
    }

    private void propsRelayout() {
        layout();
        invalidate();
    }

    private boolean effectiveSwipe(Btn b, BtnCfg cfg) {
        return cfg.swipeMode == SW_AUTO ? defaultAims(b) : cfg.swipeMode == SW_SWIPE;
    }

    private static String propsTitle(Btn b) {
        String n = b.label != null && b.label.length() > 0 ? b.label : (b.id != null ? b.id : "CONTROL");
        return (b.uid != null ? "COPY OF " : "") + n;
    }

    // ================================================================================================
    // Panels (small popups that leave the game window's focus alone)
    // ================================================================================================

    private interface SliderCb { void on(int v, boolean commit); }

    private int dp(float v) { return (int) (v * density + 0.5f); }

    private LinearLayout panelRoot() {
        LinearLayout col = new LinearLayout(getContext());
        col.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(10);
        col.setPadding(pad, pad, pad, pad);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xF0121410);
        bg.setCornerRadius(dp(12));
        bg.setStroke(dp(1), 0xFFC8A040);
        col.setBackground(bg);
        return col;
    }

    private TextView uiText(String s) {
        TextView t = new TextView(getContext());
        t.setText(s);
        t.setTextColor(0xFFFFE6A0);
        t.setTextSize(13f);
        return t;
    }

    private TextView uiTitle(String s) {
        TextView t = uiText(s);
        t.setTextSize(16f);
        t.setTypeface(t.getTypeface(), android.graphics.Typeface.BOLD);
        t.setPadding(0, 0, 0, dp(6));
        return t;
    }

    private TextView uiChip(String s, View.OnClickListener l) {
        TextView t = uiText(s);
        t.setGravity(Gravity.CENTER);
        t.setTypeface(t.getTypeface(), android.graphics.Typeface.BOLD);
        t.setMinHeight(dp(36));
        t.setPadding(dp(8), dp(4), dp(8), dp(4));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF2B2D22);
        bg.setCornerRadius(dp(8));
        bg.setStroke(dp(1), 0xFFC8A040);
        t.setBackground(bg);
        t.setClickable(true);
        if (l != null) t.setOnClickListener(l);
        return t;
    }

    /** A horizontal row; each child gets its weight. */
    private LinearLayout uiRow(View[] views, float[] weights) {
        LinearLayout row = new LinearLayout(getContext());
        row.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < views.length; i++) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weights[i]);
            lp.setMargins(dp(2), dp(3), dp(2), dp(3));
            row.addView(views[i], lp);
        }
        return row;
    }

    private interface FloatCb { void on(float v, boolean commit); }

    /** A smooth slider on a logarithmic scale from min to max: fine steps at low values, wide ones up to the ceiling. */
    private View uiSliderLog(final String name, final float min, final float max, float val, final String unit,
                             final FloatCb cb) {
        final double span = Math.log(max / min);
        double clamped = Math.max(min, Math.min(max, val));
        LinearLayout box = new LinearLayout(getContext());
        box.setOrientation(LinearLayout.VERTICAL);
        final TextView head = uiText(String.format(Locale.US, "%s: %.1f%s", name, (float) clamped, unit));
        SeekBar bar = new SeekBar(getContext());
        bar.setMax(1000);
        bar.setProgress((int) Math.round(1000.0 * Math.log(clamped / min) / span));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            private float valueAt(int progress) {
                float v = (float) (min * Math.exp(span * progress / 1000.0));
                return Math.max(min, Math.min(max, Math.round(v * 10f) / 10f));
            }

            @Override
            public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                float v = valueAt(progress);
                head.setText(String.format(Locale.US, "%s: %.1f%s", name, v, unit));
                if (fromUser) cb.on(v, false);
            }

            @Override
            public void onStartTrackingTouch(SeekBar sb) { }

            @Override
            public void onStopTrackingTouch(SeekBar sb) { cb.on(valueAt(sb.getProgress()), true); }
        });
        box.addView(head);
        box.addView(bar);
        box.setPadding(0, dp(2), 0, dp(2));
        return box;
    }

    private static String sliderText(String name, int v, float div, String unit) {
        return div == 1f ? name + ": " + v + unit : String.format(Locale.US, "%s: %.1f%s", name, v / div, unit);
    }

    private View uiSlider(final String name, final int min, int max, int val, final float div, final String unit,
                          final SliderCb cb) {
        LinearLayout box = new LinearLayout(getContext());
        box.setOrientation(LinearLayout.VERTICAL);
        final TextView head = uiText(sliderText(name, val, div, unit));
        SeekBar bar = new SeekBar(getContext());
        bar.setMax(max - min);
        bar.setProgress(val - min);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                head.setText(sliderText(name, min + progress, div, unit));
                if (fromUser) cb.on(min + progress, false);
            }

            @Override
            public void onStartTrackingTouch(SeekBar sb) { }

            @Override
            public void onStopTrackingTouch(SeekBar sb) { cb.on(min + sb.getProgress(), true); }
        });
        box.addView(head);
        box.addView(bar);
        box.setPadding(0, dp(2), 0, dp(2));
        return box;
    }

    /** Shows a panel; gravity: horizontal placement (START, END or CENTER_HORIZONTAL), always at the top. */
    private PopupWindow showPanel(LinearLayout col, int gravity, int widthPx) {
        ScrollView sv = new ScrollView(getContext());
        sv.addView(col, new ViewGroup.LayoutParams(widthPx, ViewGroup.LayoutParams.WRAP_CONTENT));
        col.measure(View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int height = Math.min(col.getMeasuredHeight(), (int) (0.94f * h));
        PopupWindow p = new PopupWindow(sv, widthPx, height);
        p.setFocusable(false);                           // the game keeps the window focus (and its immersive mode)
        p.setOutsideTouchable(false);
        try {
            p.showAtLocation(this, Gravity.TOP | gravity, dp(8), (int) (0.03f * h));
        } catch (RuntimeException ex) {
            GameActivity.log("[touch] panel not shown: " + ex.getMessage());
            return null;
        }
        return p;
    }

    private int panelWidth() { return Math.max(dp(220), Math.min(dp(300), (int) (0.46f * w))); }

    private void dismissProps() {
        if (propsPopup == null) return;
        try {
            propsPopup.dismiss();
        } catch (RuntimeException ignored) {
        }
        propsPopup = null;
        saveHudConfig();
    }

    private void dismissGyro() {
        if (gyroPopup == null) return;
        try {
            gyroPopup.dismiss();
        } catch (RuntimeException ignored) {
        }
        gyroPopup = null;
        saveGyro();
    }

    private void dismissSwipe() {
        if (swipePopup == null) return;
        try {
            swipePopup.dismiss();
        } catch (RuntimeException ignored) {
        }
        swipePopup = null;
        saveSwipe();
    }

    private void dismissPopups() {
        dismissProps();
        dismissGyro();
        dismissSwipe();
    }

    /** The properties of one control: scale, alpha, shape, static / camera swipe, hold / toggle, keys, copy, delete. */
    private void showPropsPanel(final Btn b) {
        dismissProps();
        if (w <= 0 || h <= 0) return;
        final BtnCfg cfg = cfgFor(b);
        LinearLayout col = panelRoot();
        col.addView(uiTitle(propsTitle(b)));
        col.addView(uiSlider("SCALE", 50, 200, Math.round(cfg.scale * 100f), 1f, "%", (v, commit) -> {
            cfg.scale = v / 100f;
            propsRelayout();
            if (commit) saveHudConfig();
        }));
        col.addView(uiSlider("ALPHA", 10, 100, cfg.alpha, 1f, "%", (v, commit) -> {
            cfg.alpha = v;
            invalidate();
            if (commit) saveHudConfig();
        }));
        final TextView shape = uiChip("", null);
        shape.setText(cfg.shape == SHAPE_RECT ? "SHAPE: RECT" : "SHAPE: CIRCLE");
        shape.setOnClickListener(x -> {
            cfg.shape = cfg.shape == SHAPE_RECT ? SHAPE_CIRCLE : SHAPE_RECT;
            shape.setText(cfg.shape == SHAPE_RECT ? "SHAPE: RECT" : "SHAPE: CIRCLE");
            propsRelayout();
            saveHudConfig();
        });
        final TextView trigger = uiChip("", null);
        trigger.setText(cfg.trigger == TRIG_TOGGLE ? "TRIGGER: TOGGLE" : "TRIGGER: HOLD");
        trigger.setOnClickListener(x -> {
            cfg.trigger = cfg.trigger == TRIG_TOGGLE ? TRIG_HOLD : TRIG_TOGGLE;
            if (cfg.trigger == TRIG_HOLD) unlatch(b);
            trigger.setText(cfg.trigger == TRIG_TOGGLE ? "TRIGGER: TOGGLE" : "TRIGGER: HOLD");
            propsRelayout();
            saveHudConfig();
        });
        col.addView(uiRow(new View[] {shape, trigger}, new float[] {1f, 1f}));
        final TextView swipe = uiChip("", null);
        swipe.setText(effectiveSwipe(b, cfg) ? "MODE: CAMERA SWIPE" : "MODE: STATIC");
        swipe.setOnClickListener(x -> {
            cfg.swipeMode = effectiveSwipe(b, cfg) ? SW_STATIC : SW_SWIPE;
            swipe.setText(effectiveSwipe(b, cfg) ? "MODE: CAMERA SWIPE" : "MODE: STATIC");
            saveHudConfig();
        });
        col.addView(uiRow(new View[] {swipe}, new float[] {1f}));
        col.addView(keyRow("KEY", cfg.key1, code -> {
            cfg.key1 = code;
            propsRelayout();
            saveHudConfig();
        }));
        col.addView(keyRow("+ KEY", cfg.key2, code -> {
            cfg.key2 = code;
            saveHudConfig();
        }));
        TextView dup = uiChip("DUPLICATE", x -> duplicateButton(b));
        TextView del = uiChip(b.uid != null ? "DELETE" : cfg.hidden ? "SHOW" : "HIDE", x -> deleteButton(b));
        col.addView(uiRow(new View[] {dup, del}, new float[] {1f, 1f}));
        if (b.uid != null) {                             // a user button can be hidden and shown without deleting it
            final TextView hide = uiChip(cfg.hidden ? "SHOW" : "HIDE", null);
            hide.setOnClickListener(x -> {
                cfg.hidden = !cfg.hidden;
                hide.setText(cfg.hidden ? "SHOW" : "HIDE");
                propsRelayout();
                saveHudConfig();
            });
            col.addView(uiRow(new View[] {hide}, new float[] {1f}));
        }
        TextView reset = uiChip("RESET", x -> {
            cfg.scale = 1f;
            cfg.alpha = 100;
            cfg.shape = SHAPE_CIRCLE;
            cfg.swipeMode = SW_AUTO;
            cfg.trigger = TRIG_HOLD;
            cfg.key1 = 0;
            cfg.key2 = 0;
            cfg.hidden = false;
            unlatch(b);
            saveHudConfig();
            propsRelayout();
            showPropsPanel(b);
        });
        TextView close = uiChip("CLOSE", x -> {
            dismissProps();
            propsSel = null;
            invalidate();
        });
        col.addView(uiRow(new View[] {reset, close}, new float[] {1f, 1f}));
        propsPopup = showPanel(col, b.x > 0.5f * w ? Gravity.START : Gravity.END, panelWidth());
        invalidate();
    }

    private interface KeyCb { void on(int code); }

    /** [<] KEY: W [>]: the arrows walk through the key list; AUTO (first key) / NONE (second key) sits at both ends. */
    private View keyRow(final String name, final int start, final KeyCb cb) {
        final int[] cur = {start};
        final String none = name.startsWith("+") ? "NONE" : "AUTO";
        final TextView label = uiChip(name + ": " + (start == 0 ? none : bindName(start)), null);
        TextView prev = uiChip("<", x -> {
            cur[0] = cycleBind(cur[0], -1);
            label.setText(name + ": " + (cur[0] == 0 ? none : bindName(cur[0])));
            cb.on(cur[0]);
        });
        TextView next = uiChip(">", x -> {
            cur[0] = cycleBind(cur[0], 1);
            label.setText(name + ": " + (cur[0] == 0 ? none : bindName(cur[0])));
            cb.on(cur[0]);
        });
        return uiRow(new View[] {prev, label, next}, new float[] {1f, 3f, 1f});
    }

    private void toggleGyroPanel() {
        if (gyroPopup != null) dismissGyro();
        else showGyroPanel();
    }

    /** The quick gyroscope settings: usable during a match, saved at once. */
    private void showGyroPanel() {
        dismissGyro();
        if (w <= 0 || h <= 0) return;
        LinearLayout col = panelRoot();
        col.addView(uiTitle("GYRO"));
        if (gyroSensor == null) {
            col.addView(uiText("NO GYROSCOPE ON THIS DEVICE"));
        } else {
            final TextView on = uiChip("", null);
            on.setText(gyroEnabled ? "GYRO: ON" : "GYRO: OFF");
            on.setOnClickListener(x -> {
                setGyroEnabled(!gyroEnabled);
                on.setText(gyroEnabled ? "GYRO: ON" : "GYRO: OFF");
                invalidate();
            });
            final TextView modeChip = uiChip("", null);
            modeChip.setText("ACTIVE: " + GYRO_MODE_NAMES[gyroMode]);
            modeChip.setOnClickListener(x -> {
                setGyroMode((gyroMode + 1) % 3);
                modeChip.setText("ACTIVE: " + GYRO_MODE_NAMES[gyroMode]);
            });
            col.addView(uiRow(new View[] {on, modeChip}, new float[] {1f, 1f}));
            final TextView inv = uiChip("", null);
            inv.setText(gyroInvertY ? "INVERT Y: ON" : "INVERT Y: OFF");
            inv.setOnClickListener(x -> {
                setGyroInvertY(!gyroInvertY);
                inv.setText(gyroInvertY ? "INVERT Y: ON" : "INVERT Y: OFF");
            });
            col.addView(uiRow(new View[] {inv}, new float[] {1f}));
            col.addView(uiSliderLog("SENSITIVITY X", 0.1f, GYRO_SENS_MAX, gyroSensitivityX, "x", (v, commit) -> {
                gyroSensitivityX = v;
                if (commit) saveGyro();
            }));
            col.addView(uiSliderLog("SENSITIVITY Y", 0.1f, GYRO_SENS_MAX, gyroSensitivityY, "x", (v, commit) -> {
                gyroSensitivityY = v;
                if (commit) saveGyro();
            }));
        }
        col.addView(uiRow(new View[] {uiChip("SWIPE SENSITIVITY >", x -> {
            dismissGyro();
            showSwipePanel();
        })}, new float[] {1f}));
        col.addView(uiRow(new View[] {uiChip("CLOSE", x -> dismissGyro())}, new float[] {1f}));
        gyroPopup = showPanel(col, Gravity.CENTER_HORIZONTAL, panelWidth());
    }

    // ================================================================================================
    // The left stick's settings (EDIT HUD+: tap the stick)
    // ================================================================================================

    private void saveStick() {
        prefs.edit().putBoolean("stick.fixed", stickFixed).putFloat("stick.radius", stickRadius)
                .putFloat("stick.knob", stickKnob).putInt("stick.alpha", stickAlphaPct)
                .putInt("stick.dead", stickDeadPct).putInt("stick.sprint", stickSprintPct)
                .putBoolean("stick.circle", stickCircleOnly).putFloat("stick.hx", stickHomeX)
                .putFloat("stick.hy", stickHomeY).putBoolean("stick.autosprint", stickAutoSprint)
                .putBoolean("stick.autolock", stickAutoLock).putBoolean("stick.instant", stickInstant).apply();
    }

    private boolean stickHit(float x, float y) {
        float dx = x - stickHomeX * w, dy = y - stickHomeY * h, r = 1.15f * stickR();
        return dx * dx + dy * dy <= r * r;
    }

    private void showStickPanel() {
        dismissProps();
        if (w <= 0 || h <= 0) return;
        LinearLayout col = panelRoot();
        col.addView(uiTitle("LEFT STICK"));
        final TextView mode = uiChip("", null);
        mode.setText(stickFixed ? "MODE: FIXED" : "MODE: FLOATING");
        mode.setOnClickListener(x -> {
            stickFixed = !stickFixed;
            mode.setText(stickFixed ? "MODE: FIXED" : "MODE: FLOATING");
            saveStick();
            invalidate();
        });
        final TextView zone = uiChip("", null);
        zone.setText(stickCircleOnly ? "ZONE: RING ONLY" : "ZONE: LEFT AREA");
        zone.setOnClickListener(x -> {
            stickCircleOnly = !stickCircleOnly;
            zone.setText(stickCircleOnly ? "ZONE: RING ONLY" : "ZONE: LEFT AREA");
            saveStick();
        });
        col.addView(uiRow(new View[] {mode, zone}, new float[] {1f, 1f}));
        final TextView autoRun = uiChip("", null);
        autoRun.setText(stickAutoSprint ? "AUTO SPRINT: ON" : "AUTO SPRINT: OFF");
        autoRun.setOnClickListener(x -> {
            stickAutoSprint = !stickAutoSprint;
            autoRun.setText(stickAutoSprint ? "AUTO SPRINT: ON" : "AUTO SPRINT: OFF");
            saveStick();
        });
        final TextView autoLock = uiChip("", null);
        autoLock.setText(stickAutoLock ? "FWD LOCK: ON" : "FWD LOCK: OFF");
        autoLock.setOnClickListener(x -> {
            stickAutoLock = !stickAutoLock;
            autoLock.setText(stickAutoLock ? "FWD LOCK: ON" : "FWD LOCK: OFF");
            saveStick();
        });
        col.addView(uiRow(new View[] {autoRun, autoLock}, new float[] {1f, 1f}));
        final TextView instant = uiChip("", null);
        instant.setText(stickInstant ? "OUTPUT: INSTANT FULL" : "OUTPUT: ANALOG STEPS");
        instant.setOnClickListener(x -> {
            stickInstant = !stickInstant;
            instant.setText(stickInstant ? "OUTPUT: INSTANT FULL" : "OUTPUT: ANALOG STEPS");
            saveStick();
        });
        col.addView(uiRow(new View[] {instant}, new float[] {1f}));
        col.addView(uiSlider("RING RADIUS", 50, 160, Math.round(stickRadius * 100f), 1f, "%", (v, commit) -> {
            stickRadius = v / 100f;
            invalidate();
            if (commit) saveStick();
        }));
        col.addView(uiSlider("CAP SIZE", 50, 150, Math.round(stickKnob * 100f), 1f, "%", (v, commit) -> {
            stickKnob = v / 100f;
            invalidate();
            if (commit) saveStick();
        }));
        col.addView(uiSlider("ALPHA", 10, 100, stickAlphaPct, 1f, "%", (v, commit) -> {
            stickAlphaPct = v;
            invalidate();
            if (commit) saveStick();
        }));
        col.addView(uiSlider("DEADZONE", 0, 50, stickDeadPct, 1f, "%", (v, commit) -> {
            stickDeadPct = v;
            if (commit) saveStick();
        }));
        col.addView(uiSlider("SPRINT THRESHOLD (AUTO)", 70, 100, stickSprintPct, 1f, "%", (v, commit) -> {
            stickSprintPct = v;
            if (commit) saveStick();
        }));
        col.addView(uiText("Sprint: Shift on foot, afterburner in a jet. Drag the ring to move it."));
        TextView reset = uiChip("RESET", x -> {
            stickFixed = false;
            stickRadius = 1f;
            stickKnob = 1f;
            stickAlphaPct = 100;
            stickDeadPct = 0;
            stickInstant = true;
            stickSprintPct = 95;
            stickCircleOnly = false;
            stickAutoSprint = false;
            stickAutoLock = false;
            stickHomeX = 0.17f;
            stickHomeY = 0.70f;
            saveStick();
            showStickPanel();
            invalidate();
        });
        TextView close = uiChip("CLOSE", x -> {
            dismissProps();
            propsElem = -1;
            invalidate();
        });
        col.addView(uiRow(new View[] {reset, close}, new float[] {1f, 1f}));
        propsPopup = showPanel(col, stickHomeX > 0.25f ? Gravity.END : Gravity.START, panelWidth());
        invalidate();
    }

    // ================================================================================================
    // Touch look / aim sensitivity per situation
    // ================================================================================================

    private void saveSwipe() {
        SharedPreferences.Editor ed = prefs.edit();
        ed.putFloat("swipe.cap", maxVehicleSwipeDelta);
        for (int i = 0; i < SWIPE_SLOTS; i++) {
            ed.putFloat("swipe.x." + i, swipeSensX[i]);
            ed.putFloat("swipe.y." + i, swipeSensY[i]);
        }
        ed.apply();
    }

    /** The gain of the touch look / aim / flight of the situation the player is in now (1.0 outside the list). */
    private float swipeSens(boolean vertical) {
        if (sit < 0 || sit >= SWIPE_SLOTS) return 1f;
        return vertical ? swipeSensY[sit] : swipeSensX[sit];
    }

    private int swipeCatIndex(int situation) {
        for (int i = 0; i < SWIPE_SITS.length; i++) if (SWIPE_SITS[i] == situation) return i;
        return -1;
    }

    private void toggleSwipePanel() {
        if (swipePopup != null) dismissSwipe();
        else showSwipePanel();
    }

    /** SWIPE SENSITIVITY: X and Y of the touch look for one situation; it follows the player's own (foot, tank,
     *  car, boat, jet, helicopter, gunner...) or is walked through by hand to set them all beforehand. */
    private void showSwipePanel() {
        if (swipePopup != null) {
            try {
                swipePopup.dismiss();
            } catch (RuntimeException ignored) {
            }
            swipePopup = null;
        }
        if (w <= 0 || h <= 0) return;
        int idx = swipeCatIndex(sit);
        if (swipeAuto) {
            if (idx >= 0) swipeCat = idx;
        } else {
            idx = swipeCat;
        }
        if (idx < 0) idx = 0;
        swipeCat = idx;
        final int situation = SWIPE_SITS[idx];
        LinearLayout col = panelRoot();
        col.addView(uiTitle("SWIPE SENSITIVITY"));
        final TextView name = uiChip(SWIPE_NAMES[idx] + (situation == sit ? " (NOW)" : ""), null);
        TextView prev = uiChip("<", x -> {
            swipeAuto = false;
            swipeCat = (swipeCat + SWIPE_SITS.length - 1) % SWIPE_SITS.length;
            showSwipePanel();
        });
        TextView next = uiChip(">", x -> {
            swipeAuto = false;
            swipeCat = (swipeCat + 1) % SWIPE_SITS.length;
            showSwipePanel();
        });
        col.addView(uiRow(new View[] {prev, name, next}, new float[] {1f, 3f, 1f}));
        final TextView auto = uiChip(swipeAuto ? "AUTO: FOLLOWS MY VEHICLE" : "AUTO: OFF (MANUAL)", null);
        auto.setOnClickListener(x -> {
            swipeAuto = !swipeAuto;
            showSwipePanel();
        });
        col.addView(uiRow(new View[] {auto}, new float[] {1f}));
        col.addView(uiSliderLog("SWIPE X", 0.1f, SWIPE_SENS_MAX, swipeSensX[situation], "x", (v, commit) -> {
            swipeSensX[situation] = v;
            if (commit) saveSwipe();
        }));
        col.addView(uiSliderLog("SWIPE Y", 0.1f, SWIPE_SENS_MAX, swipeSensY[situation], "x", (v, commit) -> {
            swipeSensY[situation] = v;
            if (commit) saveSwipe();
        }));
        col.addView(uiSliderLog("VEHICLE LIMIT / FRAME", VEH_CAP_MIN, VEH_CAP_MAX, maxVehicleSwipeDelta, "", (v, commit) -> {
            maxVehicleSwipeDelta = v;                    // the most a turret swipe sends per frame; the rest is dropped
            if (commit) saveSwipe();
        }));
        col.addView(uiText("Multiplies the launcher's look / aim / flight speed for this situation. The limit cuts a ground vehicle's swipe per frame (tanks, APCs, AA, cars, boats, turrets); raise it if the turret is too slow at high sensitivity."));
        TextView reset = uiChip("RESET", x -> {
            swipeSensX[situation] = 1f;
            swipeSensY[situation] = 1f;
            saveSwipe();
            showSwipePanel();
        });
        TextView close = uiChip("CLOSE", x -> dismissSwipe());
        col.addView(uiRow(new View[] {reset, close}, new float[] {1f, 1f}));
        swipePopup = showPanel(col, Gravity.CENTER_HORIZONTAL, panelWidth());
    }

    // ================================================================================================
    // The 8-way D-pad and the right look stick
    // ================================================================================================

    private float dpadR() { return DPAD_R * h * dpadRadius; }

    private float rlsR() { return RLS_R * h * rlsRadius; }

    private int elemAlpha(int a, int pct) { return alphaAt(a, settings.opacity * pct / 100); }

    private boolean dpadHit(float x, float y) {
        float dx = x - dpadHomeX * w, dy = y - dpadHomeY * h, r = 1.15f * dpadR();
        return dx * dx + dy * dy <= r * r;
    }

    private boolean rlsHit(float x, float y) {
        float dx = x - rlsHomeX * w, dy = y - rlsHomeY * h, r = 1.15f * rlsR();
        return dx * dx + dy * dy <= r * r;
    }

    /** A touch in the left area: the stick, the D-pad or both. The D-pad ring may lie on the stick's; with
     *  "shared" one finger then drives both (the pad's keys and the stick's), otherwise only the D-pad. */
    private boolean leftPadDown(Track t, float x, float y) {
        boolean stickOk = stickMode() != SM_NONE && stickZoneOk(x, y);
        boolean pad = dpadOn && dpadHit(x, y);
        if (pad && !(dpadShared && stickOk)) {
            dpadDown(t, true);
            return true;
        }
        if (stickOk) {
            stickDown(t);
            if (pad) dpadDown(t, false);
            return true;
        }
        return false;
    }

    private void dpadDown(Track t, boolean alone) {
        if (dpadTrack != null && dpadTrack != t) {       // the newest finger drives the pad
            Track o = dpadTrack;
            o.dpad = false;
            if (o.kind == T_DPAD) o.kind = T_IGNORE;
        }
        dpadTrack = t;
        t.dpad = true;
        t.dsec = -1;
        t.dax = dpadFloat ? t.x : dpadHomeX * w;
        t.day = dpadFloat ? t.y : dpadHomeY * h;
        if (alone) {
            t.kind = T_DPAD;
            t.drag = D_NONE;
        }
        dpadUpdate(t);
    }

    /** The finger is gone or the pad was taken over: its keys go up. */
    private void dpadEnd(Track t) {
        t.dpad = false;
        if (t == dpadTrack) {
            dpadTrack = null;
            setDpadKeys(0, true);
        }
    }

    private void dpadUpdate(Track t) {
        if (t != dpadTrack) return;
        int mask = 0;
        if (!drawerOpen) {
            float r = dpadR();
            float nx = (t.x - t.dax) / r, ny = (t.day - t.y) / r;      // up is positive
            float mag = (float) Math.sqrt(nx * nx + ny * ny);
            float dz = Math.max(dpadDeadPct / 100f, STICK_EDGE_MIN);   // 0 % still ignores a 6 % jitter
            if (mag >= (t.dsec >= 0 ? Math.max(0.02f, dz - 0.03f) : dz) && mag > 0f) {
                float ang = (float) Math.toDegrees(Math.atan2(nx, ny));   // 0 up, 90 right, -90 left
                t.dsec = dpadSector(ang, t.dsec);
                mask = SECTOR_KEYS[t.dsec];
            } else {
                t.dsec = -1;
            }
        } else {
            t.dsec = -1;
        }
        setDpadKeys(mask, true);
    }

    /** Eight sectors: the four diagonals are dpadDiagDeg wide (the neighbours' keys overlap there), the cardinals
     *  take the rest; 6 degrees of hysteresis against the sector held. */
    private int dpadSector(float ang, int prev) {
        float half = dpadDiagDeg / 2f;
        float q = ((ang % 90f) + 90f) % 90f;
        float toAxis = Math.min(q, 90f - q);
        int target;
        if (toAxis <= 45f - half) {
            target = ((Math.round(ang / 90f) % 4 + 4) % 4) * 2;
        } else {
            target = ((((int) Math.floor(ang / 90f)) % 4 + 4) % 4) * 2 + 1;
        }
        if (prev >= 0 && prev != target) {
            float halfWidth = (prev & 1) == 0 ? 45f - half : half;
            if (Math.abs(angleDiff(ang, prev * 45f)) <= halfWidth + 6f) target = prev;
        }
        return target;
    }

    private void setDpadKeys(int mask, boolean keepPress) {
        padKey(KW, (mask & K_W) != 0, keepPress);
        padKey(KA, (mask & K_A) != 0, keepPress);
        padKey(KS, (mask & K_S) != 0, keepPress);
        padKey(KD, (mask & K_D) != 0, keepPress);
        dpadMask = mask;
    }

    private void padKey(int code, boolean on, boolean keepPress) {
        if (on) hold(code, OWN_DPAD, 0);
        else if (keepPress) release(code, OWN_DPAD);
        else drop(code, OWN_DPAD);
    }

    private void rlsDown(Track t) {
        if (rlsTrack != null && rlsTrack != t) {
            rlsTrack.kind = T_IGNORE;
            rlsTrack.drag = D_NONE;
        }
        rlsTrack = t;
        t.kind = T_RLOOK;
        t.drag = D_RLOOK;
    }

    /** The D-pad and the right look stick when nothing is pressed or while a finger is on them. */
    private void drawPadElements(Canvas c) {
        if (drawerOpen || roseOverlay) return;
        if (dpadOn) {
            float cx = dpadHomeX * w, cy = dpadHomeY * h, r = dpadR();
            fill.setColor(Color.argb(elemAlpha(40, dpadAlphaPct), 20, 20, 20));
            c.drawCircle(cx, cy, r, fill);
            ring.setColor(Color.argb(elemAlpha(150, dpadAlphaPct), 120, 230, 140));
            c.drawCircle(cx, cy, r, ring);
            for (int k = 0; k < 8; k++) {
                double a = Math.toRadians(k * 45);
                float px = cx + (float) Math.sin(a) * r * 0.72f, py = cy - (float) Math.cos(a) * r * 0.72f;
                boolean lit = dpadTrack != null && SECTOR_KEYS[k] == dpadMask && dpadMask != 0;
                fill.setColor(Color.argb(elemAlpha(lit ? 230 : 70, dpadAlphaPct), 120, 230, 140));
                c.drawCircle(px, py, r * (lit ? 0.11f : 0.06f), fill);
            }
            if (dpadTrack != null) {
                Track t = dpadTrack;
                float dx = t.x - t.dax, dy = t.y - t.day, d = (float) Math.sqrt(dx * dx + dy * dy);
                if (d > r) {
                    dx = dx * r / d;
                    dy = dy * r / d;
                }
                fill.setColor(Color.argb(elemAlpha(120, dpadAlphaPct), 120, 230, 140));
                c.drawCircle(t.dax + dx, t.day + dy, r * 0.35f, fill);
            }
        }
        if (rlsOn) {
            float cx = rlsHomeX * w, cy = rlsHomeY * h, r = rlsR();
            fill.setColor(Color.argb(elemAlpha(40, rlsAlphaPct), 20, 20, 20));
            c.drawCircle(cx, cy, r, fill);
            ring.setColor(Color.argb(elemAlpha(160, rlsAlphaPct), 255, 170, 70));
            c.drawCircle(cx, cy, r, ring);
            float dx = 0, dy = 0;
            if (rlsTrack != null) {                      // the cap follows the finger; lifted, it is in the centre
                dx = rlsTrack.x - cx;
                dy = rlsTrack.y - cy;
                float d = (float) Math.sqrt(dx * dx + dy * dy);
                if (d > r) {
                    dx = dx * r / d;
                    dy = dy * r / d;
                }
            }
            fill.setColor(Color.argb(elemAlpha(rlsTrack != null ? 150 : 90, rlsAlphaPct), 255, 170, 70));
            c.drawCircle(cx + dx, cy + dy, r * 0.38f, fill);
            drawSmall(c, "LOOK", cx, cy - r - 0.03f * h, r, 120);
        }
    }

    // ---- elements in EDIT HUD+

    private boolean elemOn(int e) { return e == E_LSTICK || (e == E_DPAD ? dpadOn : rlsOn); }

    private float elemX(int e) { return e == E_DPAD ? dpadHomeX : e == E_RLS ? rlsHomeX : stickHomeX; }

    private float elemY(int e) { return e == E_DPAD ? dpadHomeY : e == E_RLS ? rlsHomeY : stickHomeY; }

    private float elemR(int e) { return e == E_DPAD ? dpadR() : e == E_RLS ? rlsR() : stickR(); }

    private void setElemPos(int e, float fx, float fy) {
        if (e == E_RLS) {
            rlsHomeX = Math.max(0.55f, Math.min(0.95f, fx));
            rlsHomeY = Math.max(0.25f, Math.min(0.95f, fy));
        } else if (e == E_DPAD) {
            dpadHomeX = Math.max(0.05f, Math.min(0.45f, fx));
            dpadHomeY = Math.max(0.40f, Math.min(0.95f, fy));
        } else {
            stickHomeX = Math.max(0.05f, Math.min(0.45f, fx));
            stickHomeY = Math.max(0.40f, Math.min(0.95f, fy));
        }
    }

    /** The elements under a point, the top layer first (the look stick, the D-pad, the left stick). */
    private int[] elemHits(float x, float y) {
        int[] order = {E_RLS, E_DPAD, E_LSTICK};
        int[] out = new int[3];
        int n = 0;
        for (int e : order) {
            if (!elemOn(e)) continue;
            float dx = x - elemX(e) * w, dy = y - elemY(e) * h, r = 1.15f * elemR(e);
            if (dx * dx + dy * dy <= r * r) out[n++] = e;
        }
        return Arrays.copyOf(out, n);
    }

    private void saveElements() {
        prefs.edit().putBoolean("dpad.on", dpadOn).putBoolean("dpad.shared", dpadShared)
                .putBoolean("dpad.float", dpadFloat).putFloat("dpad.hx", dpadHomeX).putFloat("dpad.hy", dpadHomeY)
                .putFloat("dpad.radius", dpadRadius).putInt("dpad.alpha", dpadAlphaPct)
                .putInt("dpad.dead", dpadDeadPct).putInt("dpad.diag", dpadDiagDeg)
                .putBoolean("rls.on", rlsOn).putFloat("rls.hx", rlsHomeX).putFloat("rls.hy", rlsHomeY)
                .putFloat("rls.radius", rlsRadius).putInt("rls.alpha", rlsAlphaPct).putInt("rls.dead", rlsDeadPct)
                .putFloat("rls.sx", rlsSensX).putFloat("rls.sy", rlsSensY).apply();
    }

    private void showElemPanel(int e) {
        propsElem = e;
        if (e == E_DPAD) showDpadPanel();
        else if (e == E_RLS) showRlsPanel();
        else showStickPanel();
    }

    private void showDpadPanel() {
        dismissProps();
        if (w <= 0 || h <= 0) return;
        LinearLayout col = panelRoot();
        col.addView(uiTitle("D-PAD (8-WAY)"));
        final TextView on = uiChip("", null);
        on.setText(dpadOn ? "D-PAD: ON" : "D-PAD: OFF");
        on.setOnClickListener(x -> {
            dpadOn = !dpadOn;
            if (!dpadOn && dpadTrack != null) dpadEnd(dpadTrack);
            on.setText(dpadOn ? "D-PAD: ON" : "D-PAD: OFF");
            saveElements();
            invalidate();
        });
        final TextView share = uiChip("", null);
        share.setText(dpadShared ? "OVER STICK: BOTH" : "OVER STICK: PAD ONLY");
        share.setOnClickListener(x -> {
            dpadShared = !dpadShared;
            share.setText(dpadShared ? "OVER STICK: BOTH" : "OVER STICK: PAD ONLY");
            saveElements();
        });
        col.addView(uiRow(new View[] {on, share}, new float[] {1f, 1f}));
        final TextView center = uiChip("", null);
        center.setText(dpadFloat ? "CENTER: WHERE I TOUCH" : "CENTER: FIXED");
        center.setOnClickListener(x -> {
            dpadFloat = !dpadFloat;
            center.setText(dpadFloat ? "CENTER: WHERE I TOUCH" : "CENTER: FIXED");
            saveElements();
        });
        col.addView(uiRow(new View[] {center}, new float[] {1f}));
        col.addView(uiSlider("RADIUS", 50, 160, Math.round(dpadRadius * 100f), 1f, "%", (v, commit) -> {
            dpadRadius = v / 100f;
            invalidate();
            if (commit) saveElements();
        }));
        col.addView(uiSlider("ALPHA", 10, 100, dpadAlphaPct, 1f, "%", (v, commit) -> {
            dpadAlphaPct = v;
            invalidate();
            if (commit) saveElements();
        }));
        col.addView(uiSlider("DEADZONE", 0, 60, dpadDeadPct, 1f, "%", (v, commit) -> {
            dpadDeadPct = v;
            if (commit) saveElements();
        }));
        col.addView(uiSlider("DIAGONAL WIDTH", 20, 70, dpadDiagDeg, 1f, "\u00B0", (v, commit) -> {
            dpadDiagDeg = v;
            if (commit) saveElements();
        }));
        col.addView(uiText("Drag the ring onto the left stick to use both. Tap the spot again to switch layers."));
        TextView reset = uiChip("RESET", x -> {
            dpadShared = true;
            dpadFloat = false;
            dpadRadius = 1f;
            dpadAlphaPct = 100;
            dpadDeadPct = 0;
            dpadDiagDeg = 45;
            dpadHomeX = 0.17f;
            dpadHomeY = 0.70f;
            saveElements();
            showDpadPanel();
            invalidate();
        });
        TextView close = uiChip("CLOSE", x -> {
            dismissProps();
            propsElem = -1;
            invalidate();
        });
        col.addView(uiRow(new View[] {reset, close}, new float[] {1f, 1f}));
        propsPopup = showPanel(col, dpadHomeX > 0.25f ? Gravity.END : Gravity.START, panelWidth());
        invalidate();
    }

    private void showRlsPanel() {
        dismissProps();
        if (w <= 0 || h <= 0) return;
        LinearLayout col = panelRoot();
        col.addView(uiTitle("RIGHT LOOK STICK"));
        final TextView on = uiChip("", null);
        on.setText(rlsOn ? "LOOK STICK: ON" : "LOOK STICK: OFF");
        on.setOnClickListener(x -> {
            rlsOn = !rlsOn;
            if (!rlsOn && rlsTrack != null) rlsTrack = null;
            on.setText(rlsOn ? "LOOK STICK: ON" : "LOOK STICK: OFF");
            saveElements();
            invalidate();
        });
        col.addView(uiRow(new View[] {on}, new float[] {1f}));
        col.addView(uiSliderLog("SENSITIVITY X", 1f, RLS_SENS_MAX, rlsSensX, "x", (v, commit) -> {
            rlsSensX = v;
            if (commit) saveElements();
        }));
        col.addView(uiSliderLog("SENSITIVITY Y", 1f, RLS_SENS_MAX, rlsSensY, "x", (v, commit) -> {
            rlsSensY = v;
            if (commit) saveElements();
        }));
        col.addView(uiSlider("RADIUS", 50, 160, Math.round(rlsRadius * 100f), 1f, "%", (v, commit) -> {
            rlsRadius = v / 100f;
            invalidate();
            if (commit) saveElements();
        }));
        col.addView(uiSlider("ALPHA", 10, 100, rlsAlphaPct, 1f, "%", (v, commit) -> {
            rlsAlphaPct = v;
            invalidate();
            if (commit) saveElements();
        }));
        col.addView(uiSlider("DEADZONE", 0, 40, rlsDeadPct, 1f, "%", (v, commit) -> {
            rlsDeadPct = v;
            if (commit) saveElements();
        }));
        col.addView(uiText("Hold it pushed and the view keeps turning: gently near the centre, fast at the rim."));
        TextView reset = uiChip("RESET", x -> {
            rlsSensX = 4f;
            rlsSensY = 4f;
            rlsRadius = 1f;
            rlsAlphaPct = 100;
            rlsDeadPct = 8;
            rlsHomeX = 0.83f;
            rlsHomeY = 0.62f;
            saveElements();
            showRlsPanel();
            invalidate();
        });
        TextView close = uiChip("CLOSE", x -> {
            dismissProps();
            propsElem = -1;
            invalidate();
        });
        col.addView(uiRow(new View[] {reset, close}, new float[] {1f, 1f}));
        propsPopup = showPanel(col, rlsHomeX > 0.5f ? Gravity.START : Gravity.END, panelWidth());
        invalidate();
    }

    /** ADD: the list of elements. Each can be switched on or off and opened for its settings. */
    private void showElementsPanel() {
        dismissProps();
        if (w <= 0 || h <= 0) return;
        LinearLayout col = panelRoot();
        col.addView(uiTitle("ELEMENTS"));
        col.addView(uiRow(new View[] {uiChip("LEFT STICK  >", x -> showElemPanel(E_LSTICK))}, new float[] {1f}));
        TextView dpadOnChip = uiChip(dpadOn ? "ON" : "OFF", x -> {
            dpadOn = !dpadOn;
            if (!dpadOn && dpadTrack != null) dpadEnd(dpadTrack);
            saveElements();
            showElementsPanel();
            invalidate();
        });
        col.addView(uiRow(new View[] {uiChip("D-PAD  >", x -> {
            if (!dpadOn) {
                dpadOn = true;
                saveElements();
            }
            showElemPanel(E_DPAD);
        }), dpadOnChip}, new float[] {3f, 1f}));
        TextView rlsOnChip = uiChip(rlsOn ? "ON" : "OFF", x -> {
            rlsOn = !rlsOn;
            if (!rlsOn) rlsTrack = null;
            saveElements();
            showElementsPanel();
            invalidate();
        });
        col.addView(uiRow(new View[] {uiChip("LOOK STICK  >", x -> {
            if (!rlsOn) {
                rlsOn = true;
                saveElements();
            }
            showElemPanel(E_RLS);
        }), rlsOnChip}, new float[] {3f, 1f}));
        col.addView(uiRow(new View[] {uiChip("+ LEFT SHIFT BUTTON", x -> addShiftButton())}, new float[] {1f}));
        col.addView(uiRow(new View[] {uiChip("+ F1-F5 SEATS", x -> {
            addMissingFKeys();
            dismissProps();
            rebuildButtons(null);
            padNote("F1-F5 ROW ADDED (SHOWN IN VEHICLES)");
        }), uiChip("+ MAP", x -> {
            for (UserCopy c : userCopies) {
                if (MAP_SRC.equals(c.src)) {
                    padNote("THE MAP BUTTON IS ALREADY THERE");
                    return;
                }
            }
            UserCopy u = new UserCopy();
            u.uid = "u" + nextUid++;
            u.src = MAP_SRC;
            u.x = 0.66f;
            u.y = 0.085f;
            userCopies.add(u);
            cfgs.put(u.uid, new BtnCfg());
            saveHudConfig();
            dismissProps();
            rebuildButtons(null);
        })}, new float[] {3f, 2f}));
        col.addView(uiText("Rings may lie on each other: tap the same spot again to reach the next layer, drag the selected one to move it."));
        col.addView(uiRow(new View[] {uiChip("CLOSE", x -> {
            dismissProps();
            propsElem = -1;
            invalidate();
        })}, new float[] {1f}));
        propsPopup = showPanel(col, Gravity.CENTER_HORIZONTAL, panelWidth());
        invalidate();
    }

    /** A Left Shift button of its own: a Hold button (or a Toggle one, in its settings), placed and sized in EDIT HUD+. */
    private void addShiftButton() {
        UserCopy u = new UserCopy();
        u.uid = "u" + nextUid++;
        u.src = SHIFT_SRC;
        u.x = 0.30f;
        u.y = 0.52f;
        userCopies.add(u);
        cfgs.put(u.uid, new BtnCfg());
        saveHudConfig();
        dismissProps();
        rebuildButtons(u.uid);
        if (propsSel != null) showPropsPanel(propsSel);
        padNote("LEFT SHIFT ADDED: DRAG IT, SET HOLD OR TOGGLE");
    }
}
