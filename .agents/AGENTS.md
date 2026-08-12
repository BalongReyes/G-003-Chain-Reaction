## Compile Rule
Always compile the project using cmd.exe /c dir /s /B src\*.java > sources.txt & javac -d build\classes @sources.txt after making code changes, as the user is using JDK 24 and NetBeans Compile on Save has issues.
