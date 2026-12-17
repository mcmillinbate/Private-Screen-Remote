.class public final Lcom/psr/privacy/OpenLockSettings;
.super Ljava/lang/Object;
.source "OpenLockSettings.smali"

# Click handler of the injected "App lock" settings row.
# Ld61; is the obfuscated kotlin Function0 of Screen Remote 4.4.3.22,
# Ln74; is the obfuscated kotlin.Unit.
.implements Ld61;


# direct methods
.method public constructor <init>()V
    .locals 0

    invoke-direct {p0}, Ljava/lang/Object;-><init>()V

    return-void
.end method


# virtual methods
.method public final a()Ljava/lang/Object;
    .locals 1

    invoke-static {}, Lcom/psr/privacy/PrivacyGuard;->openSettings()V

    sget-object v0, Ln74;->a:Ln74;

    return-object v0
.end method
