package com.blog.service;

import com.blog.entity.Article;
import com.blog.entity.Category;
import com.blog.entity.Comment;
import com.blog.entity.User;
import com.blog.mapper.ArticleMapper;
import com.blog.mapper.CategoryMapper;
import com.blog.mapper.CommentMapper;
import com.blog.mapper.MediaMapper;
import com.blog.mapper.UserMapper;
import com.blog.media.service.MediaReferenceService;
import com.blog.service.impl.ArticleServiceImpl;
import com.blog.service.impl.CategoryServiceImpl;
import com.blog.service.impl.CommentServiceImpl;
import com.blog.service.impl.UserServiceImpl;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

import java.lang.reflect.Constructor;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 验证全部业务 Service 已切换为 Spring 托管的 MyBatis Mapper 构造器依赖注入。
 */
public class ServiceConstructorInjectionTest {

    @Test
    public void articleServiceShouldUseInjectedMapper() {
        Article expected = new Article();
        ArticleMapper articleMapper = mock(ArticleMapper.class);
        when(articleMapper.selectById(7)).thenReturn(expected);

        Article actual = new ArticleServiceImpl(
                articleMapper,
                mock(CommentMapper.class),
                mock(MediaMapper.class),
                mock(MediaReferenceService.class),
                mock(CacheService.class)
        ).findById(7);

        assertSame(expected, actual);
    }

    @Test
    public void categoryServiceShouldUseInjectedMapper() {
        Category expected = new Category();
        CategoryMapper categoryMapper = mock(CategoryMapper.class);
        when(categoryMapper.selectById(7)).thenReturn(expected);

        Category actual = new CategoryServiceImpl(
                categoryMapper,
                mock(ArticleMapper.class),
                mock(CommentMapper.class),
                mock(MediaMapper.class),
                mock(CacheService.class)
        ).findById(7);

        assertSame(expected, actual);
    }

    @Test
    public void commentServiceShouldUseInjectedMapper() {
        List<Comment> expected = Collections.singletonList(new Comment());
        CommentMapper commentMapper = mock(CommentMapper.class);
        when(commentMapper.selectByArticleId(7)).thenReturn(expected);

        List<Comment> actual = new CommentServiceImpl(
                commentMapper,
                mock(ArticleMapper.class)
        ).findByArticleId(7);

        assertSame(expected, actual);
    }

    @Test
    public void userServiceShouldUseInjectedMapper() {
        User expected = new User();
        UserMapper userMapper = mock(UserMapper.class);
        when(userMapper.selectById(7)).thenReturn(expected);

        User actual = new UserServiceImpl(
                userMapper,
                mock(MediaMapper.class),
                new BCryptPasswordEncoder(4),
                mock(CacheService.class)
        ).findById(7);

        assertSame(expected, actual);
    }

    @Test
    public void serviceImplementationsShouldBeSpringManagedWithAutowiredConstructors() {
        Class<?>[] serviceImpls = {
                ArticleServiceImpl.class,
                CategoryServiceImpl.class,
                CommentServiceImpl.class,
                UserServiceImpl.class
        };
        for (Class<?> implClass : serviceImpls) {
            assertNotNull(implClass.getSimpleName() + " 必须标注 @Service",
                    implClass.getAnnotation(Service.class));
            boolean hasAutowiredCtor = false;
            for (Constructor<?> ctor : implClass.getConstructors()) {
                if (ctor.isAnnotationPresent(Autowired.class)) {
                    hasAutowiredCtor = true;
                }
            }
            assertTrue(implClass.getSimpleName() + " 必须通过 @Autowired 构造器注入依赖", hasAutowiredCtor);
        }
    }

    @Test
    public void servicesShouldRejectNullPrimaryMapperImmediately() {
        NullPointerException articleEx = assertThrows(
                NullPointerException.class,
                () -> new ArticleServiceImpl(
                        null,
                        mock(CommentMapper.class),
                        mock(MediaMapper.class),
                        mock(MediaReferenceService.class),
                        mock(CacheService.class)
                )
        );
        assertTrue(articleEx.getMessage().contains("articleMapper"));

        NullPointerException categoryEx = assertThrows(
                NullPointerException.class,
                () -> new CategoryServiceImpl(
                        null,
                        mock(ArticleMapper.class),
                        mock(CommentMapper.class),
                        mock(MediaMapper.class),
                        mock(CacheService.class)
                )
        );
        assertTrue(categoryEx.getMessage().contains("categoryMapper"));

        NullPointerException commentEx = assertThrows(
                NullPointerException.class,
                () -> new CommentServiceImpl(null, mock(ArticleMapper.class))
        );
        assertTrue(commentEx.getMessage().contains("commentMapper"));

        NullPointerException userEx = assertThrows(
                NullPointerException.class,
                () -> new UserServiceImpl(
                        null,
                        mock(MediaMapper.class),
                        new BCryptPasswordEncoder(4),
                        mock(CacheService.class)
                )
        );
        assertTrue(userEx.getMessage().contains("userMapper"));
    }

    @Test
    public void readmeShouldDocumentServiceConstructorInjection() throws Exception {
        String readme = Files.readString(Paths.get("..", "README.md"), StandardCharsets.UTF_8);

        assertTrue(readme.contains("Service 构造器依赖注入"));
    }
}
