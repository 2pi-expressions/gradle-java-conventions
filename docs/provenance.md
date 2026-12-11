# How the Gradle Java Conventions came to be

I've set up Java builds both personally and at work, often putting the same
practices into place again. I want a developer to find a problem close to where
it was introduced and be able to come back later and see why the check exists.
The pace at which changes can arrive has changed a lot more than those needs
have. Keeping the practices together made them easier for me to apply
consistently.

There are plenty of Gradle conventions already. The choices in these are the
ones I came to depend on, including how to explain a failure and how much
evidence to keep. I wanted other maintainers to be able to see those choices
together and decide where they made sense in their own builds.
[See what the conventions configure](../README.md#what-the-convention-plugins-configure)

## Where AI helped and where review mattered

Using AI gave me a chance to assemble and explain practices I'd applied in
several settings, at a cost in time that made sharing them realistic. It also
made their purpose more pressing. As the pace picks up, whether from agents or
from the rest of the build and delivery process, I want the feedback to stay
useful. Experience still mattered when deciding what should stop the build and
what a developer could do about it.

## Putting the checks into the build

I chose to devote substantial effort to combating slop and catching other
quality problems. I wanted checks that run consistently and give developers
useful feedback close to the change. Compiler warnings stop the build. Static
analysis requires new findings to be assessed and old exceptions to be reviewed
when they no longer match. JavaDoc checks make it hard for new declarations to
go undocumented. Tests can read a seed supplied through the build invocation.
Coverage reports say which suites produced the numbers and distinguish measured
gaps from decisions about how to address them. Dependency inventories record
the resolved dependencies and the license information supplied for them. These
checks bring the same expectations to a person's patch and an agent's. I
reviewed the main policy and implementation choices personally, with
line-by-line review covering only part of the source.
[What the conventions check](../README.md#what-the-convention-plugins-configure) · [How coverage is reported](../README.md#report-test-coverage-in-markdown)

I wanted maintainers to have enough explanation to adopt a check, understand a
failure, or decide why a rule belongs in their build. That is also why the
project includes an agent skill grounded in the same commands and reports. For
delivery, the build supports reproducible archives, and the release procedure
ties staged plugin artifacts and their sources and JavaDoc to a checked
version.
[Agent workflow](../README.md#give-coding-agents-the-same-checks-as-ci) · [Build and release](contributors/releasing.md)

## Who can use it

It helps to have the same build tell you the same thing whoever wrote the
change. A maintainer can use the plugins and reports in an existing Java build
and decide which checks are worth adopting. If you're trying an agent, giving
it a failing check is a good way to see where it can help and where you still
need to make the call. Once agents are part of the normal workflow, those same
results give everyone something specific to review before accepting a change.

## A shared home for the work

I use these conventions in my own Java builds. I’ll likely adjust them where
I see a reason to.

I’d be grateful for feedback and contributions. The 2π Expressions profile
explains why I wanted a common home for this work.
[About 2π Expressions](https://github.com/2pi-expressions)
