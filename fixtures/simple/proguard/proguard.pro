-injars ../../boot/fixture-simple.jar
-outjars ../../boot/fixture-obfuscated.jar
-libraryjars <java.home>/jmods/java.base.jmod(!**.jar;!module-info.class)

-dontshrink
-dontoptimize
-dontwarn

-keep,allowobfuscation class tr.ibb.phoenix.fixture.simple.** {
    *;
}

-printmapping mapping.txt
