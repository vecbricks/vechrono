# Changelog

All notable changes to vechrono are listed here, newest first, in the form of
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/). vechrono is at 0.x: a minor version may
break the API and a patch may not (`AGENTS.md`, "Releases"). A pull request that changes what a
user sees adds its line under `Unreleased`; a change to tests, docs or the build alone does not.
A line for a breaking change starts with `**Breaking:**` and says what a client must do. The
contract of every version is the same: each live lane of each function equals the result of the
function's `java.time` definition on that lane's argument, with the running JVM's rules, to the
nanosecond, inside the domain of the steps or the table it was given (`PLAN.md`, "The contract").

## [Unreleased]
