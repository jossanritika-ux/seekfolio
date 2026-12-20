package design.seekfolio.ingest;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class RobotsRulesTest {

    @Test
    void anEmptyFileAllowsEverything() {
        assertThat(RobotsRules.parse("").allows("/anything")).isTrue();
        assertThat(RobotsRules.allowAll().allows("/")).isTrue();
    }

    @Test
    void disallowAllBlocksEverything() {
        assertThat(RobotsRules.disallowAll().allows("/")).isFalse();
        assertThat(RobotsRules.disallowAll().allows("/v1/x")).isFalse();
    }

    @Test
    void theStarGroupAppliesWhenNoGroupNamesUs() {
        RobotsRules rules = RobotsRules.parse("User-agent: *\nDisallow: /private\n");
        assertThat(rules.allows("/private/x")).isFalse();
        assertThat(rules.allows("/public")).isTrue();
    }

    @Test
    void ourOwnGroupReplacesTheStarGroup() {
        RobotsRules rules = RobotsRules.parse("""
                User-agent: *
                Disallow: /
                User-agent: SeekFolio
                Disallow: /secret
                """);
        assertThat(rules.allows("/open")).isTrue();
        assertThat(rules.allows("/secret/1")).isFalse();
    }

    @Test
    void anotherCrawlersGroupIsIgnored() {
        assertThat(RobotsRules.parse("User-agent: Googlebot\nDisallow: /\n").allows("/x")).isTrue();
    }

    @Test
    void consecutiveUserAgentLinesShareTheirRules() {
        RobotsRules rules = RobotsRules.parse("User-agent: Other\nUser-agent: SeekFolio\nDisallow: /a\n");
        assertThat(rules.allows("/a")).isFalse();
    }

    @Test
    void theLongestRuleWinsAndAllowWinsATie() {
        RobotsRules rules = RobotsRules.parse("""
                User-agent: *
                Disallow: /docs
                Allow: /docs/public
                Disallow: /tie
                Allow: /tie
                """);
        assertThat(rules.allows("/docs/private")).isFalse();
        assertThat(rules.allows("/docs/public/page")).isTrue();
        assertThat(rules.allows("/tie")).isTrue();
    }

    @Test
    void wildcardsAndEndAnchorsAreHonoured() {
        RobotsRules rules = RobotsRules.parse("User-agent: *\nDisallow: /*.json$\nDisallow: /a*b\n");
        assertThat(rules.allows("/x/data.json")).isFalse();
        assertThat(rules.allows("/x/data.json?v=1")).isTrue();
        assertThat(rules.allows("/a-long-b")).isFalse();
        assertThat(rules.allows("/a-long")).isTrue();
    }

    @Test
    void anEmptyDisallowAllowsEverythingAndCommentsAreIgnored() {
        RobotsRules rules = RobotsRules.parse("User-agent: * # everyone\nDisallow: # nothing\n");
        assertThat(rules.allows("/x")).isTrue();
    }

    @Test
    void theQueryStringIsPartOfTheMatchedTarget() {
        RobotsRules rules = RobotsRules.parse("User-agent: *\nDisallow: /search?q=\n");
        assertThat(rules.allows("/search?q=design")).isFalse();
        assertThat(rules.allows("/search")).isTrue();
    }

    @Test
    void matchingIsCaseInsensitiveForFieldNamesAndAgent() {
        RobotsRules rules = RobotsRules.parse("USER-AGENT: SEEKFOLIO\nDISALLOW: /x\n");
        assertThat(rules.allows("/x")).isFalse();
    }
}
