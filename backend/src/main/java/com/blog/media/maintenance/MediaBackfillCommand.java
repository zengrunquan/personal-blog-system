package com.blog.media.maintenance;

import com.blog.PersonalBlogApplication;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * 历史媒体回填命令；默认 dry-run，只有显式 {@code --apply} 才允许写入媒体元数据和引用。
 */
public final class MediaBackfillCommand {

    private static final Logger LOGGER = LoggerFactory.getLogger(MediaBackfillCommand.class);

    private MediaBackfillCommand() {
    }

    public static void main(String[] args) {
        boolean apply = parseApply(args);
        try (ConfigurableApplicationContext context = new SpringApplicationBuilder(PersonalBlogApplication.class)
                .web(WebApplicationType.NONE)
                .properties("blog.media.cleanup-enabled=false")
                .run()) {
            MediaBackfillService backfillService = context.getBean(MediaBackfillService.class);
            ObjectMapper objectMapper = context.getBean(ObjectMapper.class);
            MediaBackfillService.BackfillReport report = backfillService.run(apply);
            System.out.println(objectMapper.writeValueAsString(report.asMap()));
        } catch (Exception error) {
            LOGGER.error(
                    "[MediaBackfillCommand#main] 历史媒体回填执行失败，apply={}",
                    apply,
                    error
            );
            throw new IllegalStateException("历史媒体回填执行失败", error);
        }
    }

    static boolean parseApply(String[] args) {
        if (args == null || args.length == 0) {
            return false;
        }
        if (args.length == 1 && "--dry-run".equals(args[0])) {
            return false;
        }
        if (args.length == 1 && "--apply".equals(args[0])) {
            return true;
        }
        throw new IllegalArgumentException("参数只能是 --dry-run 或 --apply（默认 --dry-run）");
    }
}
