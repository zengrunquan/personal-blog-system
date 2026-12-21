package com.blog.api.servlet;

import com.blog.api.support.DtoMapper;
import com.blog.service.ArticleService;
import com.blog.service.CategoryService;
import com.blog.service.UserService;

import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

@WebServlet("/api/home")
public class HomeApiServlet extends BaseApiServlet {

    private final ArticleService articleService;
    private final CategoryService categoryService;
    private final UserService userService;

    HomeApiServlet(
            ArticleService articleService,
            CategoryService categoryService,
            UserService userService
    ) {
        this.articleService = Objects.requireNonNull(articleService, "articleService 不能为空");
        this.categoryService = Objects.requireNonNull(categoryService, "categoryService 不能为空");
        this.userService = Objects.requireNonNull(userService, "userService 不能为空");
    }

    @Override
    protected void doGet(HttpServletRequest request, HttpServletResponse response) throws IOException {
        execute(request, response, () -> {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("featuredArticles", DtoMapper.toArticleDtos(articleService.findPublished(1, 6)));
            data.put("categories", DtoMapper.toCategoryDtos(categoryService.findAllWithPublishedArticleCount()));
            data.put("stats", Map.of(
                    "articles", articleService.getPublishedTotalCount(),
                    "categories", categoryService.getTotalCount(),
                    "authors", userService.getTotalCount()
            ));
            writeSuccess(response, data);
        });
    }
}
