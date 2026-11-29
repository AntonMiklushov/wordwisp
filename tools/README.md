# Generator

`sh ./gradlew :tools:run` preserves existing Daily records and fills the
calendar through day 3,649. The archive carries its own grid words.
Bonus classification uses the app lexicon.

For pre-release use, `sh ./gradlew :tools:run --args=--regenerate-dailies`
replaces the entire Daily calendar from scratch.
